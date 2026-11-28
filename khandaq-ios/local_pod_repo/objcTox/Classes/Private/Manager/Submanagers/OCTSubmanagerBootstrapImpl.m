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

#import <arpa/inet.h>
#import <ifaddrs.h>
#import <net/if.h>
#import <netdb.h>
#import <netinet/in.h>
#import <time.h>

static const NSTimeInterval kDidConnectDelay = 1.0; // in seconds (KHANDAQ #iOS slow-connect: was 2.0)
static const NSTimeInterval kIterationTime = 3.0; // in seconds (KHANDAQ #iOS slow-connect: was 5.0)

/// Seconds on a clock that only goes forward, also while the device sleeps: the planner's rests and handshakes.
static NSTimeInterval OCTBootstrapClock(void)
{
    return (NSTimeInterval)clock_gettime_nsec_np(CLOCK_MONOTONIC) / (NSTimeInterval)NSEC_PER_SEC;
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
@property (strong, nonatomic) NSObject *nodesLock;

/// KHANDAQ (RU wave 1): what each pass hands to toxcore, by the rules of docs/NETWORK.md.
@property (strong, nonatomic) OCTBootstrapPlanner *planner;
/// KHANDAQ (RU wave 1, C10): the last passes, for "Copy diagnostics".
@property (strong, nonatomic) OCTBootstrapPassLog *passLog;
/// Where a caller's host name is looked up: never the tox queue.
@property (strong, nonatomic) dispatch_queue_t resolverQueue;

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

@implementation OCTSubmanagerBootstrapImpl
@synthesize dataSource = _dataSource;
@synthesize passPace = _passPace;

- (void)dealloc
{
    @synchronized(self.bootstrappingLock) {
        self.bootstrappingCancelled = YES;
    }
}

#pragma mark -  Lifecycle

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _addedNodes = [NSMutableArray new];
    _predefinedNodes = @[];
    _nodesLock = [NSObject new];
    _planner = [OCTBootstrapPlanner new];
    _passLog = [OCTBootstrapPassLog new];
    _resolverQueue = dispatch_queue_create("me.dvor.objcTox.OCTBootstrapResolverQueue", DISPATCH_QUEUE_SERIAL);
    _bootstrappingLock = [NSObject new];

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

    if (data.length == 0) {
        OCTLogWarn(@"Bootstrap: nodes.json missing or empty at %@", file ?: @"(nil)");
        return;
    }

    NSArray<OCTNode *> *nodes = [OCTBootstrapPlanner nodesFromJSONData:data];

    if (! nodes) {
        OCTLogWarn(@"Bootstrap: nodes.json is not a list of nodes");
        return;
    }

    @synchronized(self.nodesLock) {
        self.predefinedNodes = nodes;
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
    [self.planner forgetFailures];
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
    OCTBootstrapPass *pass = [self.planner planPassWithNodes:nodes
                                                relaysReport:report
                                                          at:started
                                                    fastOnly:fastOnly
                                                        ipv6:OCTBootstrapHasGlobalIPv6()];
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
                                                                       resting:pass.restingRelays]];

    OCTLogInfo(@"bootstrap pass (%@%@%@): udp=%lu/%lu relays=[%@] connected=%lu settling=%lu resting=%lu ms=%.0f",
               reason,
               fastOnly ? @", fast set" : @"",
               slowPace ? @", restricted network" : @"",
               (unsigned long)udpSent,
               (unsigned long)udpTotal,
               [pass.relayEndpoints componentsJoinedByString:@", "],
               (unsigned long)pass.connectedRelays,
               (unsigned long)pass.settlingRelays,
               (unsigned long)pass.restingRelays,
               took * 1000.0);
}

/// The nodes of a pass: a caller's, then nodes.json, read now if no pass had it yet.
- (NSArray<OCTNode *> *)passNodes
{
    BOOL hasList;

    @synchronized(self.nodesLock) {
        hasList = (self.predefinedNodes.count > 0);
    }

    if (! hasList) {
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
