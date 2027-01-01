// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTWakeService.h"

#import "OCTProfileDefaults.h"
#import "OCTPushPreview.h"
#import "OCTSubmanagerChats.h"

/// The book in the profile's defaults: contact key -> [the time the address came (Unix ms), dead (0 or 1)].
static NSString *const kOCTWakeBookKey = @"KQWakeAddresses";
static const int64_t kOCTWakeDayMs = 24LL * 3600LL * 1000LL;
/// W8: at most this many wakes in flight for the profile, and one started a second.
static const NSInteger kOCTWakeMostInFlight = 2;
static const int64_t kOCTWakeStartGapMs = 1000;
/// Section 4: at most 8 KiB of an answer read; more is no answer.
static const NSUInteger kOCTWakeAnswerLimit = 8192;
/// Section 4: the phones' user agent, so that the relay's log does not tell one client from another.
static NSString *const kOCTWakeUserAgent = @"Mozilla/5.0 (Windows NT 6.1; rv:60.0) Gecko/20100101 Firefox/60.0";

static int64_t OCTWakeWallClockMs(void)
{
    return (int64_t)([[NSDate date] timeIntervalSince1970] * 1000.0);
}

#pragma mark - The book

@interface OCTWakeAddressBook ()

@property (nonatomic, copy) NSDictionary *_Nullable (^load)(void);
@property (nonatomic, copy) void (^save)(NSDictionary *_Nullable book);

@end

@implementation OCTWakeAddressBook

+ (instancetype)profileBook
{
    return [[self alloc] initWithLoad:^NSDictionary *{
        return [OCTProfileDefaults dictionaryForKey:kOCTWakeBookKey];
    } save:^(NSDictionary *book) {
        [OCTProfileDefaults setObject:book forKey:kOCTWakeBookKey];
    }];
}

- (instancetype)initWithLoad:(NSDictionary *_Nullable (^)(void))load save:(void (^)(NSDictionary *_Nullable book))save
{
    self = [super init];
    if (self) {
        _load = [load copy];
        _save = [save copy];
    }
    return self;
}

- (nullable NSArray *)entryForKey:(NSString *)key
{
    id entry = self.load()[key];
    return ([entry isKindOfClass:[NSArray class]] && [entry count] == 2) ? entry : nil;
}

- (void)writeKey:(NSString *)key at:(int64_t)at dead:(BOOL)dead
{
    NSMutableDictionary *book = [self.load() mutableCopy] ?: [NSMutableDictionary dictionary];
    book[key] = @[@(at), @(dead ? 1 : 0)];
    self.save(book);
}

- (int64_t)addressAtForKey:(NSString *)key
{
    return [[self entryForKey:key][0] longLongValue];
}

- (BOOL)isDeadForKey:(NSString *)key
{
    return [[self entryForKey:key][1] boolValue];
}

- (void)addressCameForKey:(NSString *)key changed:(BOOL)changed at:(int64_t)now
{
    NSArray *entry = [self entryForKey:key];
    const int64_t at = [entry[0] longLongValue];
    if (changed || entry == nil || [entry[1] boolValue] || now - at >= kOCTWakeDayMs || now < at) {
        [self writeKey:key at:now dead:NO];
    }
}

- (int64_t)addressAtForKey:(NSString *)key orFirstSeenAt:(int64_t)now
{
    const int64_t at = [self addressAtForKey:key];
    if (at != 0) {
        return at;
    }
    [self writeKey:key at:now dead:[self isDeadForKey:key]];
    return now;
}

- (void)markDeadForKey:(NSString *)key
{
    NSArray *entry = [self entryForKey:key];
    [self writeKey:key at:(entry ? [entry[0] longLongValue] : OCTWakeWallClockMs()) dead:YES];
}

- (void)forgetKey:(NSString *)key
{
    NSMutableDictionary *book = [self.load() mutableCopy];
    if (book[key] == nil) {
        return;
    }
    [book removeObjectForKey:key];
    self.save(book);
}

@end

@implementation OCTWakeFacts
@end

#pragma mark - The service

@interface OCTWakeService ()

@property (nonatomic, strong, readwrite) OCTWakePlan *plan;
@property (nonatomic, strong, readwrite) OCTWakeAddressBook *book;
/// Wait and call: contact key -> since (Unix ms).
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSNumber *> *calls;
/// W10: the event id of each Wait and call, one for all its wakes.
@property (nonatomic, strong) NSMutableDictionary<NSString *, NSString *> *callIds;
/// What the last check read of each contact, and its address.
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTWakeFacts *> *lastFacts;
@property (nonatomic, strong) NSMutableDictionary<NSString *, OCTWakeAddress *> *addresses;
@property (nonatomic, assign) NSInteger inFlight;
@property (nonatomic, assign) int64_t lastStart;
@property (nonatomic, assign) BOOL checkQueued;
@property (nonatomic, assign) NSUInteger timerGeneration;
@property (nonatomic, assign) int64_t timerAt;
@property (nonatomic, assign) BOOL saidHeld;

@end

@implementation OCTWakeService

- (instancetype)initWithBook:(OCTWakeAddressBook *)book
{
    self = [super init];
    if (! self) {
        return nil;
    }
    _plan = [OCTWakePlan new];
    _book = book;
    _calls = [NSMutableDictionary dictionary];
    _callIds = [NSMutableDictionary dictionary];
    _lastFacts = [NSMutableDictionary dictionary];
    _addresses = [NSMutableDictionary dictionary];
    _facts = ^NSArray<OCTWakeFacts *> *(NSSet<NSString *> *keys) {
        return @[];
    };
    _nodeOnline = ^BOOL {
        return NO;
    };
    _route = ^KhandaqRelayRoute * {
        return [KhandaqRelayRoute heldRoute];
    };
    _ownKey = ^NSString *{
        return nil;
    };
    _send = ^(NSURLRequest *request, KhandaqRelayRoute *route, void (^answered)(NSInteger status)) {
        [KhandaqPushWakeTransport sendRequest:request
                                        route:route
                                configuration:[NSURLSessionConfiguration ephemeralSessionConfiguration]
                                     delegate:[KhandaqPushWakeTransport pinningDelegate]
                                   completion:^(NSData *data, NSURLResponse *response, NSError *error) {
            NSHTTPURLResponse *http = [response isKindOfClass:[NSHTTPURLResponse class]] ? (NSHTTPURLResponse *)response : nil;
            const BOOL answer = (error == nil && http != nil && data.length <= kOCTWakeAnswerLimit);
            answered(answer ? http.statusCode : -1);
        }];
    };
    _now = ^int64_t {
        return OCTWakeWallClockMs();
    };
    _log = ^(NSString *line) {
        NSLog(@"%@", line);
    };
    _schedule = ^(int64_t atMs, dispatch_block_t block) {
        const int64_t wait = MAX((int64_t)0, atMs - OCTWakeWallClockMs());
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW, wait * (int64_t)NSEC_PER_MSEC), dispatch_get_main_queue(), block);
    };
    NSString *secret = [[NSBundle mainBundle] objectForInfoDictionaryKey:@"KhandaqPushRelayAuthSecret"];
    _secret = [secret isKindOfClass:[NSString class]] ? secret : @"";
    return self;
}

#pragma mark - Checks

- (void)poke
{
    if (self.checkQueued) {
        return;
    }
    self.checkQueued = YES;
    __weak OCTWakeService *weakSelf = self;
    dispatch_async(dispatch_get_main_queue(), ^{
        OCTWakeService *strongSelf = weakSelf;
        strongSelf.checkQueued = NO;
        [strongSelf check];
    });
}

- (void)checkAt:(int64_t)atMs
{
    const int64_t now = self.now();
    if (self.timerAt != 0 && self.timerAt <= atMs && self.timerAt > now) {
        return;
    }
    self.timerAt = atMs;
    const NSUInteger generation = ++self.timerGeneration;
    __weak OCTWakeService *weakSelf = self;
    self.schedule(atMs, ^{
        OCTWakeService *strongSelf = weakSelf;
        if (strongSelf == nil || strongSelf.timerGeneration != generation) {
            return;
        }
        strongSelf.timerAt = 0;
        [strongSelf check];
    });
}

- (void)check
{
    const int64_t now = self.now();
    KhandaqRelayRoute *route = self.route();
    // KHANDAQ (docs/NETWORK.md rule 49): a held network sends no wake.
    if (route.kind == KhandaqRelayRouteKindHeld) {
        if (! self.saidHeld) {
            self.saidHeld = YES;
            self.log(@"Wake: none, the network is held");
        }
        return;
    }
    [self readFactsAt:now];
    while (YES) {
        if (self.inFlight >= kOCTWakeMostInFlight) {
            // The answer checks again.
            return;
        }
        if (self.lastStart != 0 && now - self.lastStart < kOCTWakeStartGapMs) {
            [self checkAt:self.lastStart + kOCTWakeStartGapMs];
            return;
        }
        NSString *key = [self.plan nextDueAt:now];
        if (key == nil) {
            break;
        }
        [self sendPlannedWakeToKey:key route:route at:now];
    }
    NSNumber *next = [self.plan nextCheckAfter:now];
    if (next != nil) {
        [self checkAt:next.longLongValue];
    }
}

- (void)readFactsAt:(int64_t)now
{
    NSArray<OCTWakeFacts *> *facts = self.facts([NSSet setWithArray:self.calls.allKeys]);
    self.plan.nodeOnline = self.nodeOnline();
    NSMutableSet<NSString *> *seen = [NSMutableSet set];
    for (OCTWakeFacts *fact in facts) {
        if (fact.key.length == 0) {
            continue;
        }
        [seen addObject:fact.key];
        self.lastFacts[fact.key] = fact;
        [self.plan setContact:fact.key online:fact.online];
        [self.plan setContact:fact.key waitingSince:fact.waitingSince];
        [self.plan setContact:fact.key callSince:self.calls[fact.key].longLongValue];
        [self takeAddress:fact.address forKey:fact.key at:now];
    }
    // The facts hold every contact of Wait and call who is still a contact: a wait for one who was removed while it
    // waited ends here (the chat that would have ended it went with them).
    for (NSString *key in self.calls.allKeys) {
        if (! [seen containsObject:key]) {
            [self.calls removeObjectForKey:key];
        }
    }
    // W6: nothing waits for the others any more.
    for (NSString *key in [self.plan contacts]) {
        if (! [seen containsObject:key]) {
            [self.lastFacts removeObjectForKey:key];
            [self.addresses removeObjectForKey:key];
            [self.plan setContact:key waitingSince:0];
            [self.plan setContact:key callSince:0];
            [self.plan setContact:key addressAt:0 dead:NO];
        }
    }
}

/// W3: the contact's address as the plan takes it: read by the contract, with its time and whether it is dead.
- (nullable OCTWakeAddress *)takeAddress:(nullable NSString *)text forKey:(NSString *)key at:(int64_t)now
{
    OCTWakeAddress *address = [OCTWakeRules addressFromText:text refusal:nil];
    if (address == nil) {
        [self.addresses removeObjectForKey:key];
        [self.plan setContact:key addressAt:0 dead:NO];
        return nil;
    }
    self.addresses[key] = address;
    [self.plan setContact:key addressAt:[self.book addressAtForKey:key orFirstSeenAt:now] dead:[self.book isDeadForKey:key]];
    return address;
}

#pragma mark - Wakes

- (void)sendPlannedWakeToKey:(NSString *)key route:(KhandaqRelayRoute *)route at:(int64_t)now
{
    OCTWakeFacts *fact = self.lastFacts[key];
    NSDictionary<NSString *, NSString *> *fields = nil;
    // The newest thing that waits shows (docs/PUSH_PREVIEWS.md): a text, or Wait and call's call (W10), one event id
    // for all the wakes of that wait.
    if (fact.waitingSince > 0 && fact.waitingSince >= self.calls[key].longLongValue && fact.waitingText.length > 0
        && self.previewFields != nil) {
        fields = self.previewFields(key, fact.waitingText, fact.waitingHash, fact.waitingSecond);
    }
    else if (self.calls[key] != nil && self.calls[key].longLongValue > fact.waitingSince && self.callIds[key] != nil
             && self.callPreviewFields != nil) {
        fields = self.callPreviewFields(key, self.callIds[key]);
    }
    [self sendWakeToKey:key address:self.addresses[key] fields:fields route:route at:now outside:NO];
}

- (void)sendWakeToKey:(NSString *)key
              address:(OCTWakeAddress *)address
               fields:(nullable NSDictionary<NSString *, NSString *> *)fields
                route:(KhandaqRelayRoute *)route
                   at:(int64_t)now
              outside:(BOOL)outside
{
    NSURLRequest *request = [self requestForAddress:address previewFields:fields];
    self.inFlight += 1;
    self.lastStart = now;
    __weak OCTWakeService *weakSelf = self;
    self.send(request, route, ^(NSInteger status) {
        dispatch_async(dispatch_get_main_queue(), ^{
            [weakSelf answered:status forKey:key outside:outside];
        });
    });
}

- (void)answered:(NSInteger)status forKey:(NSString *)key outside:(BOOL)outside
{
    self.inFlight = MAX((NSInteger)0, self.inFlight - 1);
    const int64_t now = self.now();
    const OCTWakeMeaning meaning = [OCTWakeRules meaningOfStatus:status];
    if (outside) {
        [self.plan answerOutsideThePlan:meaning forContact:key at:now];
    }
    else {
        [self.plan answer:meaning forContact:key at:now];
    }
    if (meaning == OCTWakeMeaningDead) {
        [self.book markDeadForKey:key];
    }
    // Section 5.9: the outcome only, never the contact, the address, the token, the route id, the capability, the
    // signature or the secret.
    switch (meaning) {
        case OCTWakeMeaningThrough:
            self.log([NSString stringWithFormat:@"Wake: went, %ld", (long)status]);
            break;
        case OCTWakeMeaningAddressBackoff:
            self.log(@"Wake: the relay asks to wait, 429");
            break;
        case OCTWakeMeaningProfileBackoff:
            self.log([NSString stringWithFormat:@"Wake: the relay refused our signature, %ld", (long)status]);
            break;
        case OCTWakeMeaningDead:
            self.log([NSString stringWithFormat:@"Wake: the relay does not know an address, %ld", (long)status]);
            break;
        case OCTWakeMeaningUsed:
            self.log([NSString stringWithFormat:@"Wake: refused, %ld", (long)status]);
            break;
        case OCTWakeMeaningNone:
            self.log(@"Wake: no answer");
            break;
    }
    [self poke];
}

- (void)startCallForKey:(NSString *)key
{
    if (! [NSThread isMainThread]) {
        NSString *theKey = [key copy];
        dispatch_async(dispatch_get_main_queue(), ^{
            [self startCallForKey:theKey];
        });
        return;
    }
    if (key.length == 0) {
        return;
    }
    self.calls[key] = @(self.now());
    self.callIds[key] = [OCTPushPreview newCallEventId];
    [self poke];
}

- (void)stopCallForKey:(NSString *)key
{
    if (! [NSThread isMainThread]) {
        NSString *theKey = [key copy];
        dispatch_async(dispatch_get_main_queue(), ^{
            [self stopCallForKey:theKey];
        });
        return;
    }
    if (key.length == 0 || self.calls[key] == nil) {
        return;
    }
    [self.calls removeObjectForKey:key];
    [self.callIds removeObjectForKey:key];
    [self poke];
}

- (void)wakeOnceKey:(NSString *)key
            address:(nullable NSString *)address
      previewFields:(nullable NSDictionary<NSString *, NSString *> *)fields
{
    // The plan is the main thread's; a caller on another thread hands the wake over.
    if (! [NSThread isMainThread]) {
        NSString *theKey = [key copy];
        NSString *theAddress = [address copy];
        NSDictionary<NSString *, NSString *> *theFields = [fields copy];
        dispatch_async(dispatch_get_main_queue(), ^{
            [self wakeOnceKey:theKey address:theAddress previewFields:theFields];
        });
        return;
    }
    KhandaqRelayRoute *route = self.route();
    if (key.length == 0 || route.kind == KhandaqRelayRouteKindHeld) {
        return;
    }
    const int64_t now = self.now();
    self.plan.nodeOnline = self.nodeOnline();
    OCTWakeAddress *wake = [self takeAddress:address forKey:key at:now];
    if (wake == nil || ! [self.plan mayWakeOutsideThePlan:key at:now]) {
        return;
    }
    // W8; one of these that cannot go now does not go at all.
    if (self.inFlight >= kOCTWakeMostInFlight || (self.lastStart != 0 && now - self.lastStart < kOCTWakeStartGapMs)) {
        return;
    }
    [self.plan beginWakeOutsideThePlan:key];
    [self sendWakeToKey:key address:wake fields:fields route:route at:now outside:YES];
}

- (BOOL)canWakeKey:(NSString *)key address:(nullable NSString *)address
{
    return self.route().kind != KhandaqRelayRouteKindHeld && [self hasAddressForKey:key address:address];
}

- (BOOL)hasAddressForKey:(NSString *)key address:(nullable NSString *)address
{
    if ([OCTWakeRules addressFromText:address refusal:nil] == nil || [self.book isDeadForKey:key]) {
        return NO;
    }
    const int64_t at = [self.book addressAtForKey:key];
    return at == 0 || self.now() - at < OCTWakeRules.addressDays * kOCTWakeDayMs;
}

#pragma mark - The request (section 4)

/// A JSON string of a preview field: base64url and hex as the relay accepts them need no escape; anything else is
/// left out by the caller's own check.
static BOOL OCTWakeFieldIsPlain(NSString *value)
{
    NSMutableCharacterSet *plain = [NSMutableCharacterSet characterSetWithCharactersInString:
                                    @"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_=+/:."];
    return value.length > 0 && [value rangeOfCharacterFromSet:[plain invertedSet]].location == NSNotFound;
}

- (NSURLRequest *)requestForAddress:(OCTWakeAddress *)address previewFields:(nullable NSDictionary<NSString *, NSString *> *)fields
{
    NSString *sender = self.ownKey() ?: @"";
    NSMutableString *body = [[NSMutableString alloc] initWithData:[OCTWakeRules bodyForAddress:address sender:sender]
                                                         encoding:NSUTF8StringEncoding];
    // docs/PUSH_PREVIEWS.md: the sealed preview and its event id ride outside the signature, only with a sender the
    // recipient can derive its key from.
    NSString *preview = fields[kOCTPushPreviewWakeFieldPreview];
    NSString *pid = fields[kOCTPushPreviewWakeFieldPid];
    if (sender.length == 64 && OCTWakeFieldIsPlain(preview) && OCTWakeFieldIsPlain(pid)) {
        [body deleteCharactersInRange:NSMakeRange(body.length - 1, 1)];
        [body appendFormat:@",\"preview\":\"%@\",\"pid\":\"%@\"}", preview, pid];
    }
    // docs/WAKE.md section 4, W10: and last, the hour a call's wake asks the push services for.
    NSString *ttl = fields[kOCTPushPreviewWakeFieldTtl];
    NSCharacterSet *notDigits = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789"] invertedSet];
    if (ttl.length > 0 && ttl.length <= 6 && [ttl rangeOfCharacterFromSet:notDigits].location == NSNotFound
        && ttl.integerValue > 0) {
        [body deleteCharactersInRange:NSMakeRange(body.length - 1, 1)];
        [body appendFormat:@",\"ttl\":%ld}", (long)ttl.integerValue];
    }
    NSMutableURLRequest *request = [NSMutableURLRequest requestWithURL:[NSURL URLWithString:OCTWakeRules.wakeURL]
                                                           cachePolicy:NSURLRequestReloadIgnoringLocalAndRemoteCacheData
                                                       timeoutInterval:10];
    request.HTTPMethod = @"POST";
    request.HTTPBody = [body dataUsingEncoding:NSUTF8StringEncoding];
    request.HTTPShouldHandleCookies = NO;
    [request setValue:@"application/json; charset=utf-8" forHTTPHeaderField:@"Content-Type"];
    [request setValue:kOCTWakeUserAgent forHTTPHeaderField:@"User-Agent"];
    [request setValue:@"*" forHTTPHeaderField:@"Accept-Language"];
    [request setValue:@"no-cache, no-store, must-revalidate" forHTTPHeaderField:@"Cache-Control"];
    [request setValue:@"no-cache" forHTTPHeaderField:@"Pragma"];
    [request setValue:@"0" forHTTPHeaderField:@"Expires"];
    if (self.secret.length > 0) {
        const int64_t ts = self.now() / 1000;
        NSString *signature = [OCTWakeRules signatureWithSecret:self.secret address:address sender:sender timestamp:ts];
        [request setValue:[@"Bearer " stringByAppendingString:signature] forHTTPHeaderField:@"Authorization"];
        [request setValue:[NSString stringWithFormat:@"%lld", (long long)ts] forHTTPHeaderField:@"X-Khandaq-Ts"];
    }
    return request;
}

@end
