// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTPushRoutes.h"

#import "OCTProfileDefaults.h"
#import "OCTPushPreview.h"
#import "OCTPushUrlValidator.h"

static const uint8_t kPacketId = 190;
static const uint8_t kSubtypeRouteAbility = 0x04;
static const uint8_t kVersion = 0x01;
static const uint8_t kWakesRoute = 0x01;
static const int64_t kAbilityWaitMs = 10 * 1000;
static const int64_t kRouteRefreshMs = 30LL * 24 * 60 * 60 * 1000;
static const int64_t kRetryMs = 60 * 1000;
static const int64_t kRetryMaxMs = 2LL * 60 * 60 * 1000;
static NSString *const kRoutePrefix = @"https://push.khandaq.org/wake?r=";
/// The friends that said they wake routes, in the profile's own store (OCTProfileDefaults).
static NSString *const kFriendsKey = @"khandaq/push-route-friends";

/// 32 lowercase hex digits (PUSH_RELAY.md "Route ids").
static BOOL OCTIsRouteId(NSString *text)
{
    if (text.length != 32) {
        return NO;
    }
    for (NSUInteger i = 0; i < text.length; i++) {
        unichar c = [text characterAtIndex:i];
        if (! ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
            return NO;
        }
    }
    return YES;
}

static BOOL OCTIsSuccess(NSInteger status)
{
    return status >= 200 && status <= 299;
}

#pragma mark - Giving

@interface OCTRouteGivingFriend : NSObject

@property (nonatomic) BOOL wakesRoute;
@property (nonatomic) BOOL online;
/// A 190/04 with bit 0 came since its link came up.
@property (nonatomic) BOOL confirmed;
/// Its packet 181 of this connection waits for its 190/04.
@property (nonatomic) BOOL deferred;
/// When its 10 s end, -1 when none.
@property (nonatomic) int64_t ends;

@end

@implementation OCTRouteGivingFriend

- (instancetype)init
{
    self = [super init];
    if (self) {
        _ends = -1;
    }
    return self;
}

@end

@interface OCTRouteGiving ()

@property (nonatomic, readonly) BOOL second;
@property (nonatomic) BOOL off;
@property (nonatomic) BOOL routeHeld;
@property (nonatomic) BOOL routeIsFailed;
@property (nonatomic, copy, readonly) void (^sink)(NSString *, OCTRouteGive);
@property (nonatomic, strong, readonly) NSMutableDictionary<NSString *, OCTRouteGivingFriend *> *friends;

@end

@implementation OCTRouteGiving

- (instancetype)initWithSecond:(BOOL)second
                           off:(BOOL)off
                     routeHeld:(BOOL)routeHeld
                   routeFailed:(BOOL)routeFailed
                    wakesRoute:(NSSet<NSString *> *)wakesRoute
                          sink:(void (^)(NSString *, OCTRouteGive))sink
{
    self = [super init];
    if (self) {
        _second = second;
        _off = off;
        _routeHeld = routeHeld;
        _routeIsFailed = routeFailed;
        _sink = [sink copy];
        _friends = [NSMutableDictionary new];
        for (NSString *key in wakesRoute) {
            [self friend:key].wakesRoute = YES;
        }
    }
    return self;
}

- (OCTRouteGivingFriend *)friend:(NSString *)key
{
    OCTRouteGivingFriend *friend = self.friends[key];
    if (friend == nil) {
        friend = [OCTRouteGivingFriend new];
        self.friends[key] = friend;
    }
    return friend;
}

- (NSArray<NSString *> *)sortedKeys
{
    return [self.friends.allKeys sortedArrayUsingSelector:@selector(compare:)];
}

- (OCTRouteGive)choiceFor:(NSString *)friendKey
{
    @synchronized(self) {
        OCTRouteGivingFriend *friend = self.friends[friendKey];
        return [OCTPushRoutes addressChoiceInSecond:self.second
                                                off:self.off
                                         wakesRoute:friend.wakesRoute
                                          routeHeld:self.routeHeld
                                        routeFailed:self.routeIsFailed];
    }
}

- (BOOL)deferred:(NSString *)friendKey
{
    @synchronized(self) {
        return self.friends[friendKey].deferred;
    }
}

- (NSSet<NSString *> *)wakesRoute
{
    @synchronized(self) {
        NSMutableSet<NSString *> *out = [NSMutableSet new];
        [self.friends enumerateKeysAndObjectsUsingBlock:^(NSString *key, OCTRouteGivingFriend *friend, BOOL *stop) {
            if (friend.wakesRoute) {
                [out addObject:key];
            }
        }];
        return out;
    }
}

- (void)give:(NSString *)key
{
    OCTRouteGivingFriend *friend = [self friend:key];
    friend.deferred = NO;
    OCTRouteGive what = [OCTPushRoutes addressChoiceInSecond:self.second
                                                         off:self.off
                                                  wakesRoute:friend.wakesRoute
                                                   routeHeld:self.routeHeld
                                                 routeFailed:self.routeIsFailed];
    if (what == OCTRouteGiveRoute || what == OCTRouteGiveToken) {
        self.sink(key, what);
    }
}

- (void)toEveryone:(BOOL)onlyWakesRoute
{
    for (NSString *key in [self sortedKeys]) {
        OCTRouteGivingFriend *friend = self.friends[key];
        if (friend.online && ! friend.deferred && (friend.wakesRoute || ! onlyWakesRoute)) {
            [self give:key];
        }
    }
}

- (void)wakesRouteNow:(NSString *)key says:(BOOL)wakes
{
    OCTRouteGivingFriend *friend = [self friend:key];
    BOOL was = friend.wakesRoute;
    friend.wakesRoute = wakes;
    if (was != wakes || friend.deferred) {
        [self give:key];
    }
}

- (void)online:(NSString *)friendKey now:(int64_t)now
{
    @synchronized(self) {
        OCTRouteGivingFriend *friend = [self friend:friendKey];
        friend.online = YES;
        friend.confirmed = NO;
        friend.ends = now + kAbilityWaitMs;
        friend.deferred = ! friend.wakesRoute;
        if (friend.wakesRoute) {
            [self give:friendKey];
        }
    }
}

- (void)offline:(NSString *)friendKey
{
    @synchronized(self) {
        OCTRouteGivingFriend *friend = [self friend:friendKey];
        friend.online = NO;
        friend.confirmed = NO;
        friend.deferred = NO;
        friend.ends = -1;
    }
}

- (void)ability:(BOOL)says from:(NSString *)friendKey
{
    @synchronized(self) {
        OCTRouteGivingFriend *friend = [self friend:friendKey];
        if (! friend.online) {
            return;
        }
        friend.confirmed = friend.confirmed || says;
        if (! says) {
            friend.ends = -1;
        }
        [self wakesRouteNow:friendKey says:says];
    }
}

- (void)endWaits:(int64_t)now
{
    @synchronized(self) {
        for (NSString *key in [self sortedKeys]) {
            OCTRouteGivingFriend *friend = self.friends[key];
            if (friend.online && friend.ends >= 0 && friend.ends <= now) {
                friend.ends = -1;
                if (! friend.confirmed) {
                    [self wakesRouteNow:key says:NO];
                }
            }
        }
    }
}

- (int64_t)nextEnd
{
    @synchronized(self) {
        int64_t next = -1;
        for (OCTRouteGivingFriend *friend in self.friends.allValues) {
            if (friend.online && friend.ends >= 0 && (next < 0 || friend.ends < next)) {
                next = friend.ends;
            }
        }
        return next;
    }
}

- (void)route
{
    @synchronized(self) {
        self.routeHeld = YES;
        self.routeIsFailed = NO;
        [self toEveryone:YES];
    }
}

- (void)token
{
    @synchronized(self) {
        self.routeHeld = NO;
        self.routeIsFailed = NO;
        [self toEveryone:NO];
    }
}

- (void)routeFailed
{
    @synchronized(self) {
        if (self.routeHeld || ! self.routeIsFailed) {
            self.routeHeld = NO;
            self.routeIsFailed = YES;
            [self toEveryone:YES];
        }
    }
}

- (void)off:(BOOL)off
{
    @synchronized(self) {
        self.off = off;
        if (off) {
            self.routeHeld = NO;
        }
    }
}

- (void)forget:(NSString *)friendKey
{
    @synchronized(self) {
        [self.friends removeObjectForKey:friendKey];
    }
}

@end

#pragma mark - Keeper

@implementation OCTRouteCall

- (instancetype)initAt:(int64_t)at kind:(NSString *)kind status:(NSInteger)status
{
    self = [super init];
    if (self) {
        _at = at;
        _kind = [kind copy];
        _status = status;
    }
    return self;
}

@end

@interface OCTRouteKeeper ()

/// The relay said it knows no routes (404 or 501): asked again at the next start.
@property (nonatomic) BOOL routesUnknown;
@property (nonatomic) BOOL refreshDue;
@property (nonatomic) NSInteger misses;
@property (nonatomic, readwrite) int64_t retryAt;

@end

@implementation OCTRouteKeeper

- (instancetype)initWithSecond:(BOOL)second
{
    self = [super init];
    if (self) {
        _second = second;
        _routeAt = -1;
    }
    return self;
}

- (BOOL)closed
{
    return self.off || (self.second && self.mainOff);
}

- (BOOL)held
{
    return self.route != nil && ! [self closed];
}

- (void)waitAfter:(int64_t)now
{
    self.misses++;
    self.retryAt = now + [OCTPushRoutes missMs:self.misses];
}

- (void)answered
{
    self.misses = 0;
    self.retryAt = 0;
}

- (nullable OCTRouteCall *)step:(int64_t)now relay:(id<OCTRouteRelay>)relay
{
    if (now < self.retryAt) {
        return nil;
    }
    if ([self closed]) {
        if (! self.revokeDue) {
            return nil;
        }
        NSInteger status = [relay revokeRoute];
        if (OCTIsSuccess(status)) {
            self.revokeDue = NO;
            [self answered];
        }
        else {
            [self waitAfter:now];
        }
        return [[OCTRouteCall alloc] initAt:now kind:@"revoke" status:status];
    }
    if (! self.token || self.routesUnknown) {
        return nil;
    }
    if (self.route == nil) {
        NSString *made = nil;
        NSInteger status = [relay askRoute:&made];
        self.capability = YES;
        if (OCTIsSuccess(status) && OCTIsRouteId(made)) {
            self.route = made;
            self.routeAt = now;
            [self answered];
        }
        else if (status == 404 || status == 501) {
            self.routesUnknown = YES;
            [self answered];
        }
        else {
            [self waitAfter:now];
        }
        return [[OCTRouteCall alloc] initAt:now kind:@"new" status:status];
    }
    if (self.refreshDue) {
        NSInteger status = [relay refreshRoute:self.route];
        if (OCTIsSuccess(status)) {
            self.routeAt = now;
            self.refreshDue = NO;
            [self answered];
        }
        else if (status == 404) {
            self.route = nil;
            self.routeAt = -1;
            self.refreshDue = NO;
            [self answered];
        }
        else {
            [self waitAfter:now];
        }
        return [[OCTRouteCall alloc] initAt:now kind:@"refresh" status:status];
    }
    return nil;
}

- (NSArray<OCTRouteCall *> *)check:(int64_t)now relay:(id<OCTRouteRelay>)relay
{
    NSMutableArray<OCTRouteCall *> *out = [NSMutableArray new];
    for (int guard = 0; guard < 8; guard++) {
        OCTRouteCall *call = [self step:now relay:relay];
        if (call == nil) {
            break;
        }
        [out addObject:call];
    }
    return out;
}

- (void)close
{
    self.revokeDue = self.capability;
    self.route = nil;
    self.routeAt = -1;
    self.refreshDue = NO;
    [self answered];
}

- (void)changeFrom:(BOOL)wasClosed
{
    if ([self closed] && ! wasClosed) {
        [self close];
    }
    else if (wasClosed && ! [self closed]) {
        self.revokeDue = NO;
        [self answered];
    }
}

- (void)start:(int64_t)now
{
    self.routesUnknown = NO;
    [self answered];
    if (self.route != nil && now - self.routeAt > kRouteRefreshMs) {
        self.refreshDue = YES;
    }
}

- (void)tokenChanged:(BOOL)has
{
    self.token = has;
    self.route = nil;
    self.routeAt = -1;
    self.refreshDue = NO;
    [self answered];
}

- (void)setOffNow:(BOOL)off
{
    BOOL was = [self closed];
    self.off = off;
    [self changeFrom:was];
}

- (void)setMainOffNow:(BOOL)mainOff
{
    BOOL was = [self closed];
    self.mainOff = mainOff;
    [self changeFrom:was];
}

@end

#pragma mark - The profile open now

/// Main queue only.
static OCTRouteGiving *sGiving;
/// Main queue only: the route id held, for the address packet 181 carries.
static NSString *sHeldRoute;
static void (^sSink)(NSString *);
static int64_t (^sClock)(void);
/// Bumped when another space opens: what was queued for the profile that was open does nothing.
static NSUInteger sGeneration;

static NSUInteger OCTGeneration(void)
{
    @synchronized([OCTPushRoutes class]) {
        return sGeneration;
    }
}

static int64_t OCTNow(void)
{
    return [OCTPushRoutes clock]();
}

static void OCTOnMain(dispatch_block_t block)
{
    if ([NSThread isMainThread]) {
        block();
    }
    else {
        dispatch_async(dispatch_get_main_queue(), block);
    }
}

@implementation OCTPushRoutes

+ (NSData *)abilityPacket
{
    const uint8_t bytes[] = {kPacketId, kSubtypeRouteAbility, kVersion, kWakesRoute};
    return [NSData dataWithBytes:bytes length:sizeof(bytes)];
}

+ (int64_t)abilityWaitMs
{
    return kAbilityWaitMs;
}

+ (int64_t)routeRefreshMs
{
    return kRouteRefreshMs;
}

+ (nullable NSNumber *)readAbility:(NSData *)packet
{
    if (packet.length != 4) {
        return nil;
    }
    const uint8_t *bytes = packet.bytes;
    if (bytes[0] != kPacketId || bytes[1] != kSubtypeRouteAbility || bytes[2] != kVersion) {
        return nil;
    }
    return @((bytes[3] & kWakesRoute) != 0);
}

+ (OCTRouteGive)addressChoiceInSecond:(BOOL)second
                                  off:(BOOL)off
                           wakesRoute:(BOOL)wakesRoute
                            routeHeld:(BOOL)routeHeld
                          routeFailed:(BOOL)routeFailed
{
    if (off) {
        return OCTRouteGiveNone;
    }
    if (wakesRoute && routeHeld) {
        return OCTRouteGiveRoute;
    }
    if (second) {
        return OCTRouteGiveNone;
    }
    if (! wakesRoute) {
        return OCTRouteGiveToken;
    }
    return routeFailed ? OCTRouteGiveToken : OCTRouteGiveKeep;
}

+ (int64_t)missMs:(NSInteger)misses
{
    NSInteger shift = MIN(MAX(misses, 1) - 1, 20);
    return MIN(kRetryMs << shift, kRetryMaxMs);
}

+ (nullable NSString *)told:(OCTRouteCall *)call
{
    if (! [call.kind isEqualToString:@"new"]) {
        return nil;
    }
    return OCTIsSuccess(call.status) ? @"route" : @"routeFailed";
}

+ (nullable void (^)(NSString *))sink
{
    @synchronized(self) {
        return sSink;
    }
}

+ (void)setSink:(nullable void (^)(NSString *))sink
{
    @synchronized(self) {
        sSink = [sink copy];
    }
}

+ (int64_t (^)(void))clock
{
    @synchronized(self) {
        return sClock ?: ^int64_t {
                   return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
        };
    }
}

+ (void)setClock:(nullable int64_t (^)(void))clock
{
    @synchronized(self) {
        sClock = [clock copy];
    }
}

/// Giving of the profile open now, its friends' wakesRoute read from the profile's store at the first use.
+ (OCTRouteGiving *)giving
{
    if (sGiving == nil) {
        BOOL second = ! OCTPushPreview.ownPushRegistered;
        NSMutableSet<NSString *> *wakes = [NSMutableSet new];
        for (id key in [OCTProfileDefaults arrayForKey:kFriendsKey] ?: @[]) {
            if ([key isKindOfClass:[NSString class]]) {
                [wakes addObject:[(NSString *)key uppercaseString]];
            }
        }
        NSUInteger generation = OCTGeneration();
        // KHANDAQ (R2 I4): the second space gives an address only while it registers push.
        BOOL off = second ? ! OCTPushPreview.secondPushRegistered : OCTPushPreview.ownPushOff;
        sGiving = [[OCTRouteGiving alloc] initWithSecond:second
                                                     off:off
                                               routeHeld:NO
                                             routeFailed:NO
                                              wakesRoute:wakes
                                                    sink:^(NSString *key, OCTRouteGive what) {
            // After what Giving does now, as the other callers of the sink send.
            dispatch_async(dispatch_get_main_queue(), ^{
                void (^sink)(NSString *) = [OCTPushRoutes sink];
                if (generation == OCTGeneration() && sink != nil) {
                    sink(key);
                }
            });
        }];
    }
    return sGiving;
}

+ (void)saveFriends
{
    NSArray<NSString *> *wakes = [[[self giving] wakesRoute].allObjects sortedArrayUsingSelector:@selector(compare:)];
    NSArray *kept = [OCTProfileDefaults arrayForKey:kFriendsKey];
    if (! [kept isEqualToArray:wakes]) {
        [OCTProfileDefaults setObject:(wakes.count > 0 ? wakes : nil) forKey:kFriendsKey];
    }
}

+ (void)friendOnline:(NSString *)publicKey
{
    if (publicKey.length == 0) {
        return;
    }
    [[self giving] online:publicKey.uppercaseString now:OCTNow()];
    NSUInteger generation = OCTGeneration();
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(kAbilityWaitMs * NSEC_PER_MSEC)),
                   dispatch_get_main_queue(), ^{
        if (generation == OCTGeneration()) {
            [OCTPushRoutes endWaits];
        }
    });
}

+ (void)friendOffline:(NSString *)publicKey
{
    if (publicKey.length > 0) {
        [[self giving] offline:publicKey.uppercaseString];
    }
}

+ (void)ability:(BOOL)says fromFriend:(NSString *)publicKey
{
    if (publicKey.length > 0) {
        [[self giving] ability:says from:publicKey.uppercaseString];
        [self saveFriends];
    }
}

+ (void)forgetFriend:(NSString *)publicKey
{
    if (publicKey.length > 0) {
        [[self giving] forget:publicKey.uppercaseString];
        [self saveFriends];
    }
}

+ (void)endWaits
{
    [[self giving] endWaits:OCTNow()];
    [self saveFriends];
}

+ (NSUInteger)generation
{
    return OCTGeneration();
}

+ (void)routeHeld:(NSString *)routeId inGeneration:(NSUInteger)generation
{
    if (! OCTIsRouteId(routeId)) {
        return;
    }
    OCTOnMain(^{
        if (generation == OCTGeneration()) {
            sHeldRoute = [routeId copy];
            [[OCTPushRoutes giving] route];
        }
    });
}

+ (void)routeFailedInGeneration:(NSUInteger)generation
{
    OCTOnMain(^{
        if (generation == OCTGeneration()) {
            sHeldRoute = nil;
            [[OCTPushRoutes giving] routeFailed];
        }
    });
}

+ (void)tokenChanged
{
    sHeldRoute = nil;
    [[self giving] token];
}

+ (void)levelOff:(BOOL)off
{
    if (off) {
        sHeldRoute = nil;
    }
    [[self giving] off:off];
}

+ (OCTRouteGive)choiceFor:(nullable NSString *)publicKey
{
    return publicKey.length == 0 ? OCTRouteGiveNone : [[self giving] choiceFor:publicKey.uppercaseString];
}

+ (BOOL)deferred:(nullable NSString *)publicKey
{
    return publicKey.length > 0 && [[self giving] deferred:publicKey.uppercaseString];
}

+ (nullable NSString *)routeAddress
{
    return sHeldRoute == nil ? nil : [kRoutePrefix stringByAppendingString:sHeldRoute];
}

+ (nullable NSString *)ownAddressForFriend:(NSString *)publicKey token:(NSString *)token give:(OCTRouteGive *)give
{
    OCTRouteGive what = [self choiceFor:publicKey];
    if (give != NULL) {
        *give = what;
    }
    if (what == OCTRouteGiveToken) {
        return [OCTPushUrlValidator ownWakeURLForToken:token friendPublicKey:publicKey];
    }
    NSString *route = [self routeAddress];
    if (what == OCTRouteGiveRoute && route != nil) {
        return [OCTPushUrlValidator ownWakeURLForRouteAddress:route token:token friendPublicKey:publicKey];
    }
    return nil;
}

+ (void)forgetHeld
{
    @synchronized(self) {
        sGeneration++;
    }
    sGiving = nil;
    sHeldRoute = nil;
}

@end
