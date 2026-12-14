// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerBootstrapImpl.h"
#import "OCTBootstrapPlanner.h"
#import "OCTNode.h"
#import "OCTTox.h"
#import "OCTLogging.h"
#import "OCTRealmManager.h"
#import "OCTSettingsStorageObject.h"

#import <Network/Network.h>
#import <arpa/inet.h>
#import <ifaddrs.h>
#import <net/if.h>
#import <netdb.h>
#import <netinet/in.h>
#import <stdatomic.h>
#import <time.h>

static const NSTimeInterval kDidConnectDelay = 1.0; // in seconds (KHANDAQ #iOS slow-connect: was 2.0)
static const NSTimeInterval kIterationTime = 3.0; // in seconds (KHANDAQ #iOS slow-connect: was 5.0)

/// Seconds on a clock that only goes forward, also while the device sleeps: the gaps between passes that "Copy
/// diagnostics" shows.
static NSTimeInterval OCTBootstrapClock(void)
{
    return (NSTimeInterval)clock_gettime_nsec_np(CLOCK_MONOTONIC) / (NSTimeInterval)NSEC_PER_SEC;
}

/// KHANDAQ (RU wave 1, docs/NETWORK.md rule 12): seconds on toxcore's clock, which stops while the device sleeps
/// (mono_time.m reads the Mach SYSTEM_CLOCK, the same as CLOCK_UPTIME_RAW): the planner's handshakes and rests. On a
/// clock that counts the sleep, a handshake toxcore still waits for looked failed, and the add after it was dropped.
static NSTimeInterval OCTBootstrapUptime(void)
{
    return (NSTimeInterval)clock_gettime_nsec_np(CLOCK_UPTIME_RAW) / (NSTimeInterval)NSEC_PER_SEC;
}

/// Whether an interface that is up has a global IPv6 address (2000::/3), so that IPv6 nodes can be reached.
static BOOL OCTBootstrapHasGlobalIPv6(void)
{
    struct ifaddrs *interfaces = NULL;

    if (getifaddrs(&interfaces) != 0) {
        return NO;
    }

    BOOL found = NO;

    for (struct ifaddrs *interface = interfaces; interface && ! found; interface = interface->ifa_next) {
        if (! interface->ifa_addr || (interface->ifa_addr->sa_family != AF_INET6)) {
            continue;
        }
        if (! (interface->ifa_flags & IFF_UP) || (interface->ifa_flags & IFF_LOOPBACK)) {
            continue;
        }

        const struct in6_addr *address = &((const struct sockaddr_in6 *)(const void *)interface->ifa_addr)->sin6_addr;
        found = ((address->s6_addr[0] & 0xE0) == 0x20);
    }

    freeifaddrs(interfaces);

    return found;
}

/// The first address of a host name in one family, as an IP literal; nil when the lookup gives none. Blocks on DNS.
static NSString *OCTBootstrapResolveHost(NSString *host, int family)
{
    struct addrinfo hints;
    memset(&hints, 0, sizeof(hints));
    hints.ai_family = family;
    hints.ai_socktype = SOCK_DGRAM;

    struct addrinfo *results = NULL;

    if ((getaddrinfo(host.UTF8String, NULL, &hints, &results) != 0) || ! results) {
        return nil;
    }

    char buffer[INET6_ADDRSTRLEN];
    NSString *literal = nil;

    for (struct addrinfo *result = results; result && ! literal; result = result->ai_next) {
        const void *address = NULL;

        if (result->ai_family == AF_INET) {
            address = &((const struct sockaddr_in *)(const void *)result->ai_addr)->sin_addr;
        }
        else if (result->ai_family == AF_INET6) {
            address = &((const struct sockaddr_in6 *)(const void *)result->ai_addr)->sin6_addr;
        }

        if (address && inet_ntop(result->ai_family, address, buffer, sizeof(buffer))) {
            literal = [NSString stringWithUTF8String:buffer];
        }
    }

    freeaddrinfo(results);

    return literal;
}

@interface OCTSubmanagerBootstrapImpl ()

/// The nodes a caller added, with IP literals only. Guarded by nodesLock.
@property (strong, nonatomic) NSMutableArray<OCTNode *> *addedNodes;
/// The nodes of nodes.json, in list order. Guarded by nodesLock.
@property (copy, nonatomic) NSArray<OCTNode *> *predefinedNodes;
/// nodes.json was read, whatever it held: a pass does not read it again. Guarded by nodesLock.
@property (assign, nonatomic) BOOL predefinedNodesRead;
@property (strong, nonatomic) NSObject *nodesLock;

/// KHANDAQ (RU wave 1): what each pass hands to toxcore, by the rules of docs/NETWORK.md.
@property (strong, nonatomic) OCTBootstrapPlanner *planner;
/// KHANDAQ (RU wave 1, C10): the last passes, for "Copy diagnostics".
@property (strong, nonatomic) OCTBootstrapPassLog *passLog;
/// Where a caller's host name is looked up: never the tox queue.
@property (strong, nonatomic) dispatch_queue_t resolverQueue;
/// KHANDAQ (RU wave 1, rule 7): the system's path, for whether it routes IPv4 at all.
@property (strong, nonatomic) nw_path_monitor_t pathMonitor;
/// The path has IPv6 and no IPv4 route: IPv6-only, NAT64 most likely. Written on the resolver queue, read on the tox
/// queue.
@property (assign, atomic) BOOL ipv6OnlyPath;

@property (assign, nonatomic) BOOL isBootstrapping;
@property (assign, nonatomic) BOOL bootstrappingCancelled;

@property (strong, nonatomic) NSObject *bootstrappingLock;

@property (assign, nonatomic) NSTimeInterval didConnectDelay;
@property (assign, nonatomic) NSTimeInterval iterationTime;

/// The next pass is the first after a network change: it sends UDP even while our node looks connected.
@property (assign, nonatomic) BOOL urgentNetworkRebootstrap;
@property (assign, nonatomic) NSTimeInterval lastUrgentRebootstrapTime;

// KHANDAQ (bootstrap loops): each bootstrap loop carries the generation it was started in, and only
// the loop of the current generation runs on. Guarded by bootstrappingLock.
@property (assign, nonatomic) NSUInteger bootstrapGeneration;

@end

@implementation OCTSubmanagerBootstrapImpl {
    /// KHANDAQ (wave 2, C2, docs/NETWORK.md rule 19): a start over asked toxcore to forget the stalls, and no forget was
    /// made since. The forget block it queued makes it, or the next offline pass if that comes first.
    atomic_bool _stallsForgetDue;
}
@synthesize dataSource = _dataSource;
@synthesize passPace = _passPace;

- (void)dealloc
{
    @synchronized(self.bootstrappingLock) {
        self.bootstrappingCancelled = YES;
    }
    if (_pathMonitor) {
        nw_path_monitor_cancel(_pathMonitor);
    }
}

#pragma mark -  Lifecycle

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _ipv6Enabled = YES;
    _addedNodes = [NSMutableArray new];
    _predefinedNodes = @[];
    _nodesLock = [NSObject new];
    _planner = [OCTBootstrapPlanner new];
    _passLog = [OCTBootstrapPassLog new];
    atomic_init(&_stallsForgetDue, false);
    _resolverQueue = dispatch_queue_create("me.dvor.objcTox.OCTBootstrapResolverQueue", DISPATCH_QUEUE_SERIAL);
    _bootstrappingLock = [NSObject new];

    // KHANDAQ (RU wave 1, rule 7): on a path without an IPv4 route every node's IPv6 address is the way in. Until the
    // monitor reports, a pass takes the families of the device's addresses, as before.
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    _pathMonitor = nw_path_monitor_create();
    nw_path_monitor_set_queue(_pathMonitor, _resolverQueue);
    nw_path_monitor_set_update_handler(_pathMonitor, ^(nw_path_t path) {
        const BOOL ipv6Only = (nw_path_get_status(path) == nw_path_status_satisfied) && nw_path_has_ipv6(path) &&
                              ! nw_path_has_ipv4(path);
        OCTSubmanagerBootstrapImpl *strongSelf = weakSelf;

        if (strongSelf && (strongSelf.ipv6OnlyPath != ipv6Only)) {
            strongSelf.ipv6OnlyPath = ipv6Only;
            OCTLogInfo(@"Bootstrap: the path %@", ipv6Only ? @"has IPv6 and no IPv4 route" : @"routes IPv4");
        }
    });
    nw_path_monitor_start(_pathMonitor);

    _didConnectDelay = kDidConnectDelay;
    _iterationTime = kIterationTime;

    return self;
}

- (void)configure
{
    OCTTox *tox = [self.dataSource managerGetTox];
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    __weak OCTTox *weakTox = tox;

    // On the tox queue while we stay offline (OCTTox): the fast set, with the caps and rests of any pass.
    tox.offlineRebootstrapHandler = ^{
        OCTTox *strongTox = weakTox;

        if (strongTox) {
            [weakSelf performPassOnTox:strongTox fastOnly:YES sendUDP:YES reason:@"offline"];
        }
    };
}

#pragma mark -  Public

- (void)addNodeWithIpv4Host:(nullable NSString *)ipv4Host
                   ipv6Host:(nullable NSString *)ipv6Host
                    udpPort:(OCTToxPort)udpPort
                   tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                  publicKey:(NSString *)publicKey
{
    NSString *ipv4 = ipv4Host.length ? [OCTBootstrapPlanner canonicalIPLiteral:ipv4Host] : nil;
    NSString *ipv6 = ipv6Host.length ? [OCTBootstrapPlanner canonicalIPLiteral:ipv6Host] : nil;
    const BOOL ipv4IsName = ipv4Host.length && ! ipv4;
    const BOOL ipv6IsName = ipv6Host.length && ! ipv6;

    if (! ipv4IsName && ! ipv6IsName) {
        [self storeAddedNodeWithIpv4:ipv4 ipv6:ipv6 udpPort:udpPort tcpPorts:tcpPorts publicKey:publicKey];
        return;
    }

    // KHANDAQ (RU wave 1, rule 8): a name is looked up here, never on the tox queue, where every pass and tox_iterate
    // would wait for it; the node joins the passes once it has an address.
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    dispatch_async(self.resolverQueue, ^{
        NSString *resolved4 = ipv4IsName ? OCTBootstrapResolveHost(ipv4Host, AF_INET) : ipv4;
        NSString *resolved6 = ipv6IsName ? OCTBootstrapResolveHost(ipv6Host, AF_INET6) : ipv6;

        if (! resolved4 && ! resolved6) {
            OCTLogWarn(@"Bootstrap: no address for %@ / %@, node not added", ipv4Host ?: @"-", ipv6Host ?: @"-");
            return;
        }

        [weakSelf storeAddedNodeWithIpv4:resolved4 ipv6:resolved6 udpPort:udpPort tcpPorts:tcpPorts publicKey:publicKey];
    });
}

- (void)addPredefinedNodes
{
    NSString *file = [[self objcToxBundle] pathForResource:@"nodes" ofType:@"json"];
    NSData *data = [NSData dataWithContentsOfFile:file];

    NSArray<OCTNode *> *nodes = (data.length > 0) ? [OCTBootstrapPlanner nodesFromJSONData:data] : nil;

    @synchronized(self.nodesLock) {
        // KHANDAQ (RU wave 1): read once, whatever it held; a pass used to read and parse it again while it had none.
        self.predefinedNodesRead = YES;

        if (nodes) {
            self.predefinedNodes = nodes;
        }
    }

    if (data.length == 0) {
        OCTLogWarn(@"Bootstrap: nodes.json missing or empty at %@", file ?: @"(nil)");
    }
    else if (! nodes) {
        OCTLogWarn(@"Bootstrap: nodes.json is not a list of nodes");
    }
}

- (void)performKhandaqBootstrapBurst
{
    // KHANDAQ (RU wave 1, docs/NETWORK.md rule 9): the fast set of nodes.json, in place of the ten hand-picked nodes
    // (three of them down) and the four host names, whose DNS ran on the tox queue. The planner's caps and rests apply.
    OCTTox *tox = [self.dataSource managerGetTox];
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;

    [tox performBlockOnToxQueue:^{
        [weakSelf performPassOnTox:tox fastOnly:YES sendUDP:YES reason:@"fast set"];
    }];
}

- (void)forgetRelayFailures
{
    // KHANDAQ (wave 2, C2): the forget is due before the planner counts the start over (forgetRelayStalls).
    [self forgetRelayStalls];
    [self.planner forgetFailures];
}

- (void)startRelaysOverOnNewNetwork:(BOOL)newNetwork
{
    [self forgetRelayStalls];
    [self.planner startOverOnNewNetwork:newNetwork];
}

/**
 * KHANDAQ (wave 2, C2, docs/NETWORK.md rules 19 and 20): the passes start over (another network and Connect again every
 * time, the app in front and a push wake at most once per 5 minutes, as ReconnectBackoffCoordinator asks): a new
 * network or a sleep breaks every socket at once, which says nothing of any relay. toxcore forgets every stall, counts
 * none for 60 s and pings the connected relays at its next turn, on the tox queue, before the pass that comes with the
 * start over.
 *
 * The forget is due before its block is queued, and before the planner counts the start over: a pass on the tox queue
 * that reads that count after the start over, one queued before the block among them, finds the forget due and makes
 * it first, so it drops nothing by the stalls of the old network; one that read it before rests nothing it drops
 * (OCTBootstrapPlanner dropped:ofNodes:at:startOversBefore:). The block finds the forget made then: one per start over.
 */
- (void)forgetRelayStalls
{
    OCTTox *tox = [self.dataSource managerGetTox];
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;

    atomic_store(&_stallsForgetDue, true);
    [tox performBlockOnToxQueue:^{
        [weakSelf forgetRelayStallsIfDueOnTox:tox];
    }];
}

/// KHANDAQ (wave 2, C2, docs/NETWORK.md rules 19 and 20): on the tox queue, the forget a start over asked for, unless
/// one was made since.
- (void)forgetRelayStallsIfDueOnTox:(OCTTox *)tox
{
    if (atomic_exchange(&_stallsForgetDue, false)) {
        [tox forgetTCPRelayStalls];
    }
}

- (void)collectWakeDiagnostics:(void (^)(NSInteger relays, OCTToxIterateTimes iterate))completion
{
    OCTTox *tox = [self.dataSource managerGetTox];

    if (! tox) {
        dispatch_async(dispatch_get_main_queue(), ^{
            completion(0, (OCTToxIterateTimes) { .sinceLast = -1.0 });
        });
        return;
    }

    [tox performBlockOnToxQueue:^{
        const NSInteger relays = (NSInteger)[OCTBootstrapPlanner connectedHostsInReport:[tox connectedTCPRelaysReport]].count;
        const OCTToxIterateTimes iterate = [tox iterateTimes];

        dispatch_async(dispatch_get_main_queue(), ^{
            completion(relays, iterate);
        });
    }];
}

- (void)collectDiagnostics:(void (^)(NSArray<OCTBootstrapRelayDiagnostics *> *relays,
                                     NSArray<OCTBootstrapPassDiagnostics *> *passes))completion
{
    OCTTox *tox = [self.dataSource managerGetTox];
    OCTBootstrapPassLog *passLog = self.passLog;

    if (! tox) {
        dispatch_async(dispatch_get_main_queue(), ^{
            completion(@[], [passLog passes]);
        });
        return;
    }

    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    [tox performBlockOnToxQueue:^{
        __strong OCTSubmanagerBootstrapImpl *strongSelf = weakSelf;
        NSArray<OCTBootstrapRelayDiagnostics *> *relays = @[];

        if (strongSelf) {
            relays = [OCTBootstrapPlanner relayDiagnosticsInReport:[tox connectedTCPRelaysReport] nodes:[strongSelf passNodes]];
        }

        NSArray<OCTBootstrapPassDiagnostics *> *passes = [passLog passes];
        dispatch_async(dispatch_get_main_queue(), ^{
            completion(relays, passes);
        });
    }];
}

- (void)rebootstrapOnNetworkChange
{
    if (self.networkHeld) {
        return;
    }
    NSTimeInterval now = [[NSDate date] timeIntervalSince1970];

    if ((now - self.lastUrgentRebootstrapTime) < 2.0) {
        OCTLogInfo(@"rebootstrapOnNetworkChange: debounced");
        return;
    }

    self.lastUrgentRebootstrapTime = now;
    OCTLogInfo(@"rebootstrapOnNetworkChange: urgent reconnect");

    // KHANDAQ (bootstrap loops): this used to set bootstrappingCancelled and clear it again a few lines
    // later, before the running loop ever looked, so that loop carried on beside the new one. Every
    // network change added a loop; a simulator was seen running 14 at once, each bootstrapping every
    // node every second. A new generation retires the running loop instead.
    NSUInteger generation;

    @synchronized(self.bootstrappingLock) {
        generation = ++self.bootstrapGeneration;
        self.bootstrappingCancelled = NO;
        self.isBootstrapping = YES;
    }

    // KHANDAQ (RU wave 1): one pass now, at the normal pace after it. It used to be the fixed burst and then every
    // node on every port and both families each second; the planner's caps now hold for it as for any pass, and its
    // order puts the fast set first.
    self.urgentNetworkRebootstrap = YES;

    [[self.dataSource managerGetTox] resetOfflineRebootstrapTimer];
    [self tryToBootstrapInGeneration:generation];

    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, (int64_t)(3 * NSEC_PER_SEC)), dispatch_get_main_queue(), ^{
        __strong OCTSubmanagerBootstrapImpl *strongSelf = weakSelf;

        if (! strongSelf) {
            return;
        }

        [[strongSelf.dataSource managerGetNotificationCenter] postNotificationName:kOCTNetworkRebootstrapCompletedNotification
                                                                            object:nil];
    });
}

- (void)bootstrap
{
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): the network is held, no pass runs (and performPassOnTox: makes none).
    if (self.networkHeld) {
        OCTLogInfo(@"network held: no bootstrap pass");
        return;
    }
    NSUInteger generation;

    @synchronized(self.bootstrappingLock) {
        if (self.isBootstrapping) {
            OCTLogWarn(@"bootstrap method called while already bootstrapping");
            return;
        }
        self.isBootstrapping = YES;
        generation = ++self.bootstrapGeneration;
    }

    OCTRealmManager *realmManager = [self.dataSource managerGetRealmManager];

    // KHANDAQ (#iOS slow-connect): the didConnectDelay exists to avoid hammering when ALREADY online.
    // On a cold launch we are offline (bootstrapDidConnect is a persisted flag, not live state), so the
    // old code needlessly waited 2s before touching the DNS-free IP nodes. Only delay when actually
    // connected right now; otherwise bootstrap immediately.
    if (realmManager.settingsStorage.bootstrapDidConnect && [self.dataSource managerIsToxConnected]) {
        OCTLogVerbose(@"did connect before, waiting about %g seconds", self.didConnectDelay);
        [self tryToBootstrapAfter:[OCTBootstrapPlanner jitteredInterval:self.didConnectDelay] generation:generation];
    }
    else {
        [self tryToBootstrapInGeneration:generation];
    }
}

#pragma mark -  Private

- (BOOL)shouldContinueBootstrappingInGeneration:(NSUInteger)generation
{
    @synchronized(self.bootstrappingLock) {
        return self.isBootstrapping && !self.bootstrappingCancelled && generation == self.bootstrapGeneration;
    }
}

- (BOOL)isRetiredBootstrapGeneration:(NSUInteger)generation
{
    @synchronized(self.bootstrappingLock) {
        return generation != self.bootstrapGeneration;
    }
}

- (void)tryToBootstrapAfter:(NSTimeInterval)after generation:(NSUInteger)generation
{
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    dispatch_after(dispatch_time(DISPATCH_TIME_NOW, after * NSEC_PER_SEC), dispatch_get_main_queue(), ^{
        __strong OCTSubmanagerBootstrapImpl *strongSelf = weakSelf;

        if (! strongSelf) {
            OCTLogInfo(@"OCTSubmanagerBootstrap is dead, seems that OCTManager was killed, quiting.");
            return;
        }

        [strongSelf tryToBootstrapInGeneration:generation];
    });
}

- (void)tryToBootstrapInGeneration:(NSUInteger)generation
{
    // A retired loop just stops: finishing would clear isBootstrapping under the loop that replaced it.
    if ([self isRetiredBootstrapGeneration:generation]) {
        return;
    }

    if (! [self shouldContinueBootstrappingInGeneration:generation]) {
        [self finishBootstrapping];
        return;
    }

    const BOOL toxConnected = [self.dataSource managerIsToxConnected];
    const BOOL urgent = self.urgentNetworkRebootstrap;
    self.urgentNetworkRebootstrap = NO;

    // Once connected, a pass only tops up the relays, and the loop ends after it.
    const BOOL sendUDP = ! toxConnected || urgent;

    OCTLogInfo(@"trying to bootstrap... (connected=%d urgent=%d)", toxConnected, urgent);

    OCTTox *tox = [self.dataSource managerGetTox];
    __weak OCTSubmanagerBootstrapImpl *weakSelf = self;
    [tox performBlockOnToxQueue:^{
        __strong OCTSubmanagerBootstrapImpl *strongSelf = weakSelf;

        if (! strongSelf || ! [strongSelf shouldContinueBootstrappingInGeneration:generation]) {
            return;
        }

        [strongSelf performPassOnTox:tox fastOnly:NO sendUDP:sendUDP reason:(urgent ? @"network change" : @"pass")];

        dispatch_async(dispatch_get_main_queue(), ^{
            __strong OCTSubmanagerBootstrapImpl *mainSelf = weakSelf;

            if (! mainSelf || ! [mainSelf shouldContinueBootstrappingInGeneration:generation]) {
                return;
            }

            if (toxConnected && ! urgent) {
                OCTRealmManager *realmManager = [mainSelf.dataSource managerGetRealmManager];
                [realmManager updateObject:realmManager.settingsStorage withBlock:^(OCTSettingsStorageObject *object) {
                    object.bootstrapDidConnect = YES;
                }];
                [mainSelf finishBootstrapping];
                return;
            }

            [mainSelf tryToBootstrapAfter:[OCTBootstrapPlanner jitteredInterval:mainSelf.iterationTime] generation:generation];
        });
    }];
}

/**
 * KHANDAQ (RU wave 1): one pass, on the tox queue: what the planner says, from the nodes and toxcore's relay report.
 * Every host is an IP literal, so no call here waits for DNS.
 */
- (void)performPassOnTox:(OCTTox *)tox fastOnly:(BOOL)fastOnly sendUDP:(BOOL)sendUDP reason:(NSString *)reason
{
    if (self.networkHeld) {
        return;
    }
    NSDate *startedAt = [NSDate date];
    const NSTimeInterval started = OCTBootstrapClock();
    NSString *report = [tox connectedTCPRelaysReport];
    BOOL slowPace = NO;

    // KHANDAQ (RU wave 1, C5): on a network that let nothing through for 3 minutes, a pass every 2 to 5 minutes, the
    // fast set only; the loop and the offline timer keep asking, so the passes never stop.
    OCTBootstrapPace (^passPace)(NSInteger) = self.passPace;

    if (passPace) {
        switch (passPace((NSInteger)[OCTBootstrapPlanner connectedHostsInReport:report].count)) {
            case OCTBootstrapPaceSkip:
                OCTLogVerbose(@"bootstrap pass (%@): restricted network, waits for the slow pace", reason);
                return;
            case OCTBootstrapPaceFastOnly:
                slowPace = YES;
                fastOnly = YES;
                break;
            case OCTBootstrapPaceFull:
                break;
        }
    }

    NSArray<OCTNode *> *nodes = [self passNodes];
    const NSTimeInterval now = OCTBootstrapUptime();
    const BOOL online = (tox.connectionStatus != OCTToxConnectionStatusNone);
    // KHANDAQ (wave 2, C2, docs/NETWORK.md rules 16 and 17): offline, a pass that runs, a slow one of the
    // restricted-network mode too, first has toxcore drop the relays that keep stalling, and only then reads the report
    // it is planned on: a dropped relay, which toxcore may still have listed connected, is gone from it, and one of the
    // list rests and is not waited for. A pass the pace skips is none and drops nothing. Online no pass drops.
    NSInteger dropped = -1;
    NSMutableArray<NSString *> *droppedKeys = [NSMutableArray new];

    if (! online) {
        // Rule 19: the start overs are counted before the forget and the drop. One on the main thread before this read
        // has its forget due or made, and a due one is made first (an online pass leaves it to its block, or to the
        // next offline pass); one after this read rests nothing of this drop.
        const NSUInteger startOvers = [self.planner startOvers];

        [self forgetRelayStallsIfDueOnTox:tox];

        NSArray<NSString *> *keys = [tox dropStalledTCPRelays];

        dropped = (NSInteger)keys.count;
        for (NSString *key in keys) {
            [droppedKeys addObject:[key substringToIndex:MIN((NSUInteger)8, key.length)]];
        }
        [self.planner dropped:keys ofNodes:nodes at:now startOversBefore:startOvers];
        report = [tox connectedTCPRelaysReport];
    }

    OCTBootstrapPass *pass = [self.planner planPassWithNodes:nodes
                                                relaysReport:report
                                                          at:now
                                                    fastOnly:fastOnly
                                                    families:[self passFamilies]
                                                      online:online];
    NSUInteger udpSent = 0;

    if (sendUDP) {
        for (OCTBootstrapEndpoint *endpoint in pass.udpEndpoints) {
            NSError *error = nil;

            if ([tox bootstrapFromHost:endpoint.host port:endpoint.port publicKey:endpoint.publicKey error:&error]) {
                udpSent++;
            }
            else {
                OCTLogWarn(@"trying to bootstrap... bootstrap failed with address %@, error %@", endpoint.address, error);
            }
        }
    }

    for (OCTBootstrapEndpoint *endpoint in pass.relayEndpoints) {
        NSError *error = nil;

        if (! [tox addTCPRelayWithHost:endpoint.host port:endpoint.port publicKey:endpoint.publicKey error:&error]) {
            OCTLogWarn(@"trying to bootstrap... tcp relay failed with address %@, error %@", endpoint.address, error);
        }
    }

    const NSTimeInterval took = OCTBootstrapClock() - started;
    const NSUInteger udpTotal = sendUDP ? pass.udpEndpoints.count : 0;

    [self.passLog recordPass:[[OCTBootstrapPassDiagnostics alloc] initWithDate:startedAt
                                                                         clock:started
                                                                      fastOnly:fastOnly
                                                                          took:took
                                                                   udpAccepted:udpSent
                                                                      udpTotal:udpTotal
                                                                   relaysAdded:pass.relayEndpoints.count
                                                                     connected:pass.connectedRelays
                                                                      settling:pass.settlingRelays
                                                                       resting:pass.restingRelays
                                                                       dropped:dropped
                                                                   droppedKeys:droppedKeys]];

    NSString *droppedLog = @"";

    if (dropped >= 0) {
        droppedLog = [NSString stringWithFormat:@" dropped=%ld%@%@",
                      (long)dropped,
                      droppedKeys.count > 0 ? @" dropped_keys=" : @"",
                      [droppedKeys componentsJoinedByString:@","]];
    }

    OCTLogInfo(@"bootstrap pass (%@%@%@): udp=%lu/%lu relays=[%@] connected=%lu settling=%lu resting=%lu ms=%.0f%@",
               reason,
               fastOnly ? @", fast set" : @"",
               slowPace ? @", restricted network" : @"",
               (unsigned long)udpSent,
               (unsigned long)udpTotal,
               [pass.relayEndpoints componentsJoinedByString:@", "],
               (unsigned long)pass.connectedRelays,
               (unsigned long)pass.settlingRelays,
               (unsigned long)pass.restingRelays,
               took * 1000.0,
               droppedLog);
}

/// The address families a pass uses (rule 7): IPv4 alone while toxcore has no IPv6 socket (Use IPv6 off, NET-04), IPv4
/// first through a proxy whatever the network, IPv6 only on a path without an IPv4 route, both while the device has a
/// global IPv6 address, IPv4 otherwise.
+ (OCTBootstrapFamilies)familiesWithIPv6:(BOOL)ipv6Enabled
                                 proxied:(BOOL)proxied
                            ipv6OnlyPath:(BOOL)ipv6OnlyPath
                              globalIPv6:(BOOL)globalIPv6
{
    if (! ipv6Enabled) {
        return OCTBootstrapFamiliesOnlyV4;
    }

    if (proxied) {
        return OCTBootstrapFamiliesProxied;
    }

    if (ipv6OnlyPath) {
        return OCTBootstrapFamiliesOnlyV6;
    }

    return globalIPv6 ? OCTBootstrapFamiliesBoth : OCTBootstrapFamiliesOnlyV4;
}

/// The families of this pass; the device's addresses are read only when they decide.
- (OCTBootstrapFamilies)passFamilies
{
    const BOOL ipv6Enabled = self.ipv6Enabled;
    const BOOL proxied = self.proxied;
    const BOOL ipv6OnlyPath = self.ipv6OnlyPath;
    const BOOL globalIPv6 = ipv6Enabled && ! proxied && ! ipv6OnlyPath && OCTBootstrapHasGlobalIPv6();

    return [OCTSubmanagerBootstrapImpl familiesWithIPv6:ipv6Enabled
                                                proxied:proxied
                                           ipv6OnlyPath:ipv6OnlyPath
                                             globalIPv6:globalIPv6];
}

/// The nodes of a pass: a caller's, then nodes.json, read now if nothing read it yet.
- (NSArray<OCTNode *> *)passNodes
{
    BOOL read;

    @synchronized(self.nodesLock) {
        read = self.predefinedNodesRead;
    }

    if (! read) {
        [self addPredefinedNodes];
    }

    @synchronized(self.nodesLock) {
        return [self.addedNodes arrayByAddingObjectsFromArray:self.predefinedNodes];
    }
}

- (void)storeAddedNodeWithIpv4:(nullable NSString *)ipv4
                          ipv6:(nullable NSString *)ipv6
                       udpPort:(OCTToxPort)udpPort
                      tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                     publicKey:(NSString *)publicKey
{
    OCTNode *node = [[OCTNode alloc] initWithIpv4Host:ipv4
                                             ipv6Host:ipv6
                                              udpPort:udpPort
                                             tcpPorts:tcpPorts
                                            publicKey:publicKey];

    @synchronized(self.nodesLock) {
        if (! [self.addedNodes containsObject:node]) {
            [self.addedNodes addObject:node];
        }
    }
}

- (void)finishBootstrapping
{
    @synchronized(self.bootstrappingLock) {
        self.isBootstrapping = NO;
    }
}

- (NSBundle *)objcToxBundle
{
    NSBundle *mainBundle = [NSBundle bundleForClass:[self class]];
    NSBundle *objcToxBundle = [NSBundle bundleWithPath:[mainBundle pathForResource:@"objcTox" ofType:@"bundle"]];

    // objcToxBundle is used when installed with CocoaPods. If we run tests/demo app mainBundle would be used.
    return objcToxBundle ?: mainBundle;
}

@end
