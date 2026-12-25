// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTBootstrapPlanner.h"
#import "OCTNode.h"

#import <arpa/inet.h>
#import <math.h>

NSString *const kOCTBootstrapTierRu = @"ru";
NSString *const kOCTBootstrapTierOther = @"other";
NSString *const kOCTBootstrapTierHosting = @"hosting";
NSString *const kOCTBootstrapTierOwn = @"own";
NSString *const kOCTBootstrapTierUnlisted = @"unlisted";
NSString *const kOCTBootstrapOwnLogName = @"custom";

static const NSUInteger kMaxNewRelays = 6;
static const NSUInteger kMaxNewRelaysPerASN = 2;
static const NSUInteger kMaxHostingUDP = 2;
static const NSUInteger kFailedPassesBeforeRest = 2;
static const NSTimeInterval kRestTime = 5.0 * 60.0;
// Rule 12: toxcore gives up on a relay's handshake after 10 s (TCP_CONNECTION_TIMEOUT), counted in whole seconds and
// noticed on a later iteration, and drops an add of a key it still holds without a word. Until then the relay is not
// added again, and not counted as failed.
static const NSTimeInterval kSettleTime = 15.0;
// KHANDAQ (iOS return to the network, rule 67): how long after a return to the screen the passes take no word of
// toxcore's that our node is online. toxcore pings each relay it lists connected at its next turn and takes one that
// does not answer within 10 s for dead (TCP_PING_TIMEOUT, noticed on a later iteration), as rule 12 counts a handshake.
static const NSTimeInterval kReturnCheckTime = 15.0;
static const NSUInteger kEnoughRelays = 3;
/// Rules 10 and 11: offline, the new relays a pass still adds though toxcore has kEnoughRelays connected, and the
/// resting ones it takes when every relay rests.
static const NSUInteger kOfflineNewRelays = 2;
/// Rule 9: a list without a fast set takes this many of its first relays as one.
static const NSUInteger kFallbackFastNodes = 8;
static const double kJitter = 0.30;
/// The passes "Copy diagnostics" shows, as many as Android's NetworkDiagnosticsReport keeps.
static const NSUInteger kPassLogCapacity = 12;

/// The address in the form inet_ntop gives, and its family; nil for anything that is not an IP literal.
static NSString *OCTCanonicalIPLiteral(id host, int *family)
{
    if (! [host isKindOfClass:[NSString class]]) {
        return nil;
    }

    NSString *trimmed = [(NSString *)host stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceAndNewlineCharacterSet]];

    if ((trimmed.length > 2) && [trimmed hasPrefix:@"["] && [trimmed hasSuffix:@"]"]) {
        trimmed = [trimmed substringWithRange:NSMakeRange(1, trimmed.length - 2)];
    }

    const char *cHost = trimmed.UTF8String;

    if (! cHost) {
        return nil;
    }

    char buffer[INET6_ADDRSTRLEN];
    struct in_addr v4;
    struct in6_addr v6;

    if ((inet_pton(AF_INET, cHost, &v4) == 1) && inet_ntop(AF_INET, &v4, buffer, sizeof(buffer))) {
        if (family) {
            *family = AF_INET;
        }
        return [NSString stringWithUTF8String:buffer];
    }

    if ((inet_pton(AF_INET6, cHost, &v6) == 1) && inet_ntop(AF_INET6, &v6, buffer, sizeof(buffer))) {
        if (family) {
            *family = AF_INET6;
        }
        return [NSString stringWithUTF8String:buffer];
    }

    return nil;
}

#pragma mark -  OCTBootstrapEndpoint

@interface OCTBootstrapEndpoint ()

- (instancetype)initWithHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey tier:(NSString *)tier;

@end

@implementation OCTBootstrapEndpoint

- (instancetype)initWithHost:(NSString *)host port:(OCTToxPort)port publicKey:(NSString *)publicKey tier:(NSString *)tier
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _host = [host copy];
    _port = port;
    _publicKey = [publicKey copy];
    _tier = [tier copy];

    BOOL isIPv6 = [host rangeOfString:@":"].location != NSNotFound;
    _address = [NSString stringWithFormat:(isIPv6 ? @"[%@]:%u" : @"%@:%u"), host, (unsigned)port];

    // KHANDAQ (task 45, docs/NETWORK.md rule 59): a node of the person's own by its port alone, as Android's log names
    // it.
    _logAddress = [tier isEqualToString:kOCTBootstrapTierOwn] ?
                  [NSString stringWithFormat:@"%@:%u", kOCTBootstrapOwnLogName, (unsigned)port] : _address;

    return self;
}

- (NSString *)description
{
    // KHANDAQ (task 45, rule 59): never the address of a node of the person's own (logAddress).
    if ([self.tier isEqualToString:kOCTBootstrapTierOwn]) {
        return self.logAddress;
    }
    return [NSString stringWithFormat:@"%@ %@", self.tier, self.address];
}

@end

#pragma mark -  OCTBootstrapPass

@interface OCTBootstrapPass ()

- (instancetype)initWithUDPEndpoints:(NSArray<OCTBootstrapEndpoint *> *)udpEndpoints
                      relayEndpoints:(NSArray<OCTBootstrapEndpoint *> *)relayEndpoints
                            fastOnly:(BOOL)fastOnly
                     connectedRelays:(NSUInteger)connectedRelays
                      settlingRelays:(NSUInteger)settlingRelays
                       restingRelays:(NSUInteger)restingRelays;

@end

@implementation OCTBootstrapPass

- (instancetype)initWithUDPEndpoints:(NSArray<OCTBootstrapEndpoint *> *)udpEndpoints
                      relayEndpoints:(NSArray<OCTBootstrapEndpoint *> *)relayEndpoints
                            fastOnly:(BOOL)fastOnly
                     connectedRelays:(NSUInteger)connectedRelays
                      settlingRelays:(NSUInteger)settlingRelays
                       restingRelays:(NSUInteger)restingRelays
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _udpEndpoints = [udpEndpoints copy];
    _relayEndpoints = [relayEndpoints copy];
    _fastOnly = fastOnly;
    _connectedRelays = connectedRelays;
    _settlingRelays = settlingRelays;
    _restingRelays = restingRelays;

    return self;
}

- (NSArray<NSString *> *)udpAddresses
{
    return [self.udpEndpoints valueForKey:@"address"];
}

- (NSArray<NSString *> *)relayAddresses
{
    return [self.relayEndpoints valueForKey:@"address"];
}

@end

#pragma mark -  A node of a pass

/// A node as a pass takes it: its key, tier and ASN, its UDP endpoints, and its relay endpoints in turn.
@interface OCTBootstrapPassNode : NSObject

@property (copy, nonatomic, readonly) NSString *key;
@property (copy, nonatomic, readonly) NSString *tier;
/// The ASN rule 3 counts: a node without one is an ASN of its own.
@property (copy, nonatomic, readonly) NSString *asnKey;
/// A node a caller added, or one of the fast set: all a fast pass takes.
@property (assign, nonatomic) BOOL first;
/// A caller's node, or an ru or other one: both address families, and UDP before the hosting nodes.
@property (assign, nonatomic, readonly) BOOL bothFamilies;
@property (copy, nonatomic, readonly) NSArray<OCTBootstrapEndpoint *> *udp;
/// The endpoints a relay goes through, one for each pass that adds it (rules 2 and 7).
@property (copy, nonatomic, readonly) NSArray<OCTBootstrapEndpoint *> *relay;
/// Every address of the node, also one this pass leaves out, to find the node in toxcore's report.
@property (copy, nonatomic, readonly) NSArray<NSString *> *allHosts;

@end

@implementation OCTBootstrapPassNode

- (instancetype)initWithNode:(OCTNode *)node key:(NSString *)key families:(OCTBootstrapFamilies)families
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _key = [key copy];
    _tier = [node.tier copy] ?: kOCTBootstrapTierOwn;
    _asnKey = node.asn.length ? [node.asn copy] : [@"key:" stringByAppendingString:key];
    _first = (node.tier == nil) || node.isFast;
    _bothFamilies = [_tier isEqualToString:kOCTBootstrapTierOwn] ||
                    [_tier isEqualToString:kOCTBootstrapTierRu] ||
                    [_tier isEqualToString:kOCTBootstrapTierOther];

    // The first IPv4 and the first IPv6 literal of the node, whichever field holds them.
    NSString *v4 = nil;
    NSString *v6 = nil;

    for (NSString *host in @[node.ipv4Host ?: @"", node.ipv6Host ?: @""]) {
        int family = 0;
        NSString *literal = OCTCanonicalIPLiteral(host, &family);

        if ((family == AF_INET) && ! v4) {
            v4 = literal;
        }
        else if ((family == AF_INET6) && ! v6) {
            v6 = literal;
        }
    }

    NSMutableArray<NSString *> *allHosts = [NSMutableArray new];
    NSMutableArray<NSString *> *hosts = [NSMutableArray new];

    if (v4) {
        [allHosts addObject:v4];
    }
    if (v6) {
        [allHosts addObject:v6];
    }
    _allHosts = [allHosts copy];

    switch (families) {
        case OCTBootstrapFamiliesOnlyV4:
            if (v4) {
                [hosts addObject:v4];
            }
            break;
        case OCTBootstrapFamiliesBoth:
            if (v4) {
                [hosts addObject:v4];
            }
            // IPv6 alone only for a node without IPv4.
            if (v6 && (_bothFamilies || ! v4)) {
                [hosts addObject:v6];
            }
            break;
        case OCTBootstrapFamiliesOnlyV6:
            // Rule 7: no IPv4 route, and toxcore makes no NAT64 address of an IPv4 literal.
            if (v6) {
                [hosts addObject:v6];
            }
            break;
        case OCTBootstrapFamiliesProxied:
            // Rule 7: through a proxy IPv4 for every node that has it, IPv6 only for one without, whatever the network.
            if (v4) {
                [hosts addObject:v4];
            }
            else if (v6) {
                [hosts addObject:v6];
            }
            break;
    }

    NSMutableArray<OCTBootstrapEndpoint *> *udp = [NSMutableArray new];

    if (node.udpPort > 0) {
        for (NSString *host in hosts) {
            [udp addObject:[[OCTBootstrapEndpoint alloc] initWithHost:host port:node.udpPort publicKey:key tier:_tier]];
        }
    }
    _udp = [udp copy];

    NSMutableArray<NSNumber *> *ports = [NSMutableArray new];

    for (NSNumber *port in node.tcpPorts) {
        if ([port isKindOfClass:[NSNumber class]] && (port.integerValue > 0) && (port.integerValue <= UINT16_MAX) &&
            ! [ports containsObject:port]) {
            [ports addObject:port];
        }
    }

    // Add n takes ports[n % P] (rule 2). With two families it also alternates them (rule 7); when P is even, plain
    // alternation would pair each port with one family only, so the second round of ports swaps the families: P = 2
    // gives v4:p0, v6:p1, v6:p0, v4:p1. Every address and port comes once in 2P adds.
    NSMutableArray<OCTBootstrapEndpoint *> *relay = [NSMutableArray new];
    const NSUInteger portCount = ports.count;
    const NSUInteger hostCount = hosts.count;

    for (NSUInteger n = 0; n < hostCount * portCount; n++) {
        const NSUInteger family = (hostCount == 1) ? 0 : ((portCount % 2 == 0) ? (n + n / portCount) % 2 : n % 2);
        OCTToxPort port = (OCTToxPort)[ports[n % portCount] unsignedIntegerValue];

        [relay addObject:[[OCTBootstrapEndpoint alloc] initWithHost:hosts[family] port:port publicKey:key tier:_tier]];
    }
    _relay = [relay copy];

    return self;
}

@end

#pragma mark -  What the planner keeps of a relay

@interface OCTBootstrapRelayState : NSObject

/// How many passes added the relay; the next one takes the endpoint at this index.
@property (assign, nonatomic) NSUInteger tries;
@property (assign, nonatomic) NSUInteger failedPasses;
@property (assign, nonatomic) NSTimeInterval addedAt;
/// NO from an add until the relay connected, or kSettleTime passed without it connecting.
@property (assign, nonatomic) BOOL settled;
@property (assign, nonatomic) NSTimeInterval restUntil;
/// Its handshake began on the network before a change: it counts against no cap, and its end is no failure.
@property (assign, nonatomic) BOOL oldNetwork;
/// A pass of rule 10 added it, offline beside kEnoughRelays connected: its end is no failure.
@property (assign, nonatomic) BOOL beyondEnough;
/// Rule 11 took it, every relay resting: it rests again from the end of a handshake that did not connect.
@property (assign, nonatomic) BOOL fallback;
/// KHANDAQ (task 45): it rested since it last connected (unansweredPassesOfKey:).
@property (assign, nonatomic) BOOL notResponding;

@end

@implementation OCTBootstrapRelayState

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _settled = YES;

    return self;
}

@end

#pragma mark -  OCTBootstrapPlanner

@interface OCTBootstrapPlanner ()

@property (strong, nonatomic) NSMutableDictionary<NSString *, OCTBootstrapRelayState *> *relayStates;
@property (assign, nonatomic) NSUInteger hostingCursor;
/// Rule 10: the key of the relay the last pass beside kEnoughRelays connected took last; the next such pass starts
/// after it. Nil: at the head of the list.
@property (copy, nonatomic, nullable) NSString *turnKey;
/// KHANDAQ (wave 2, C2): the start overs so far (startOvers).
@property (assign, nonatomic) NSUInteger startOverCount;
/// KHANDAQ (iOS return to the network, rule 67): until then, on the clock of the passes, a pass plans as offline
/// whatever our node's status (doubtConnectedRelaysAt:).
@property (assign, nonatomic) NSTimeInterval doubtUntil;

@end

@implementation OCTBootstrapPlanner

#pragma mark -  Lifecycle

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _relayStates = [NSMutableDictionary new];

    return self;
}

#pragma mark -  The list

+ (nullable NSArray<OCTNode *> *)nodesFromJSONData:(NSData *)data
{
    if (data.length == 0) {
        return nil;
    }

    id parsed = [NSJSONSerialization JSONObjectWithData:data options:0 error:nil];

    if (! [parsed isKindOfClass:[NSDictionary class]]) {
        return nil;
    }

    NSArray *entries = ((NSDictionary *)parsed)[@"nodes"];

    if (! [entries isKindOfClass:[NSArray class]]) {
        return nil;
    }

    NSMutableArray<OCTNode *> *nodes = [NSMutableArray new];

    for (id entry in entries) {
        OCTNode *node = [entry isKindOfClass:[NSDictionary class]] ? [self nodeFromJSONEntry:entry] : nil;

        if (node) {
            [nodes addObject:node];
        }
    }

    return [nodes copy];
}

+ (nullable OCTNode *)nodeFromJSONEntry:(NSDictionary *)entry
{
    if ([self unsignedValue:entry[@"last_ping"]] == 0) {
        // Never seen online.
        return nil;
    }

    id publicKey = entry[@"public_key"];
    NSCharacterSet *notHex = [[NSCharacterSet characterSetWithCharactersInString:@"0123456789abcdefABCDEF"] invertedSet];

    if (! [publicKey isKindOfClass:[NSString class]] || ([publicKey length] != kOCTToxPublicKeyLength) ||
        ([publicKey rangeOfCharacterFromSet:notHex].location != NSNotFound)) {
        return nil;
    }

    // Rule 8: a name would need DNS, so a field that holds no IP literal counts as empty.
    int family4 = 0;
    int family6 = 0;
    NSString *ipv4 = OCTCanonicalIPLiteral(entry[@"ipv4"], &family4);
    NSString *ipv6 = OCTCanonicalIPLiteral(entry[@"ipv6"], &family6);

    if (family4 != AF_INET) {
        ipv4 = nil;
    }
    if (family6 != AF_INET6) {
        ipv6 = nil;
    }
    if (! ipv4 && ! ipv6) {
        return nil;
    }

    const NSUInteger port = [self unsignedValue:entry[@"port"]];
    const BOOL udpUp = [self boolValue:entry[@"status_udp"] whenAbsent:YES];
    const OCTToxPort udpPort = (udpUp && (port > 0) && (port <= UINT16_MAX)) ? (OCTToxPort)port : 0;

    NSMutableArray<NSNumber *> *tcpPorts = [NSMutableArray new];
    id listedPorts = entry[@"tcp_ports"];

    if ([self boolValue:entry[@"status_tcp"] whenAbsent:YES] && [listedPorts isKindOfClass:[NSArray class]]) {
        for (id listed in listedPorts) {
            const NSUInteger tcpPort = [self unsignedValue:listed];

            if ((tcpPort > 0) && (tcpPort <= UINT16_MAX) && ! [tcpPorts containsObject:@(tcpPort)]) {
                [tcpPorts addObject:@(tcpPort)];
            }
        }
    }

    if ((udpPort == 0) && (tcpPorts.count == 0)) {
        return nil;
    }

    NSString *tier = entry[@"tier"];

    if (! [@[kOCTBootstrapTierRu, kOCTBootstrapTierOther, kOCTBootstrapTierHosting] containsObject:tier ?: @""]) {
        // Not one of the list's tiers: as careful as with hosting.
        tier = kOCTBootstrapTierHosting;
    }

    id asn = entry[@"asn"];
    NSString *asnString = @"";

    if ([asn isKindOfClass:[NSString class]]) {
        asnString = asn;
    }
    else if ([asn isKindOfClass:[NSNumber class]]) {
        asnString = [asn stringValue];
    }

    return [[OCTNode alloc] initWithIpv4Host:ipv4
                                    ipv6Host:ipv6
                                     udpPort:udpPort
                                    tcpPorts:tcpPorts
                                   publicKey:[publicKey uppercaseString]
                                        tier:tier
                                         asn:asnString
                                        fast:[self boolValue:entry[@"fast"] whenAbsent:NO]];
}

+ (NSUInteger)unsignedValue:(id)value
{
    if ([value isKindOfClass:[NSNumber class]] || [value isKindOfClass:[NSString class]]) {
        const long long number = [value longLongValue];
        return (number > 0) ? (NSUInteger)number : 0;
    }

    return 0;
}

+ (BOOL)boolValue:(id)value whenAbsent:(BOOL)absent
{
    if ([value isKindOfClass:[NSNumber class]]) {
        return [value boolValue];
    }

    return absent;
}

+ (nullable NSString *)canonicalIPLiteral:(NSString *)host
{
    return OCTCanonicalIPLiteral(host, NULL);
}

#pragma mark -  Timing

+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval unit:(double)unit
{
    const double clamped = isnan(unit) ? 0.5 : MAX(0.0, MIN(1.0, unit));

    return interval * (1.0 - kJitter + 2.0 * kJitter * clamped);
}

+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval
{
    return [self jitteredInterval:interval unit:(double)arc4random_uniform(1000001) / 1000000.0];
}

#pragma mark -  A pass

- (OCTBootstrapPass *)planPassWithNodes:(NSArray<OCTNode *> *)nodes
                           relaysReport:(nullable NSString *)report
                                     at:(NSTimeInterval)now
                               fastOnly:(BOOL)fastOnly
                               families:(OCTBootstrapFamilies)families
                                 online:(BOOL)online
{
    NSArray<OCTBootstrapPassNode *> *passNodes = [OCTBootstrapPlanner passNodesFromNodes:nodes families:families];

    // The relays toxcore has connected, by the addresses its report names, and their ASNs.
    NSMutableDictionary<NSString *, OCTBootstrapPassNode *> *nodeByHost = [NSMutableDictionary new];

    for (OCTBootstrapPassNode *node in passNodes) {
        for (NSString *host in node.allHosts) {
            if (! nodeByHost[host]) {
                nodeByHost[host] = node;
            }
        }
    }

    NSArray<NSString *> *connectedHosts = [OCTBootstrapPlanner connectedHostsInReport:report];
    NSMutableSet<NSString *> *connected = [NSMutableSet new];
    NSMutableSet<NSString *> *connectedASNs = [NSMutableSet new];

    for (NSString *host in connectedHosts) {
        OCTBootstrapPassNode *node = nodeByHost[host];

        if (node) {
            [connected addObject:node.key];
            [connectedASNs addObject:node.asnKey];
        }
    }

    @synchronized(self) {
        const NSUInteger resting = [self judgeRelaysWithConnected:connected at:now];
        // Rule 67: for kReturnCheckTime after a return to the screen, our node's status proves nothing of the relays
        // toxcore lists connected; rules 10 and 11 take it as offline.
        const BOOL confirmed = online && (now >= self.doubtUntil);

        // Rule 6: UDP to the nodes of both families first, then to at most 2 hosting nodes, in turn.
        NSMutableArray<OCTBootstrapEndpoint *> *udp = [NSMutableArray new];
        NSMutableArray<OCTBootstrapPassNode *> *hosting = [NSMutableArray new];

        for (OCTBootstrapPassNode *node in passNodes) {
            if (fastOnly && ! node.first) {
                continue;
            }

            if (node.bothFamilies) {
                [udp addObjectsFromArray:node.udp];
            }
            else if (node.udp.count > 0) {
                [hosting addObject:node];
            }
        }

        if (hosting.count > 0) {
            const NSUInteger take = MIN(kMaxHostingUDP, hosting.count);

            for (NSUInteger i = 0; i < take; i++) {
                [udp addObjectsFromArray:hosting[(self.hostingCursor + i) % hosting.count].udp];
            }
            self.hostingCursor = (self.hostingCursor + take) % hosting.count;
        }

        // Rules 1 to 3 and 5: relays in list order, within the caps, without the connected, settling and resting.
        NSUInteger settling = 0;
        NSMutableDictionary<NSString *, NSNumber *> *perASN = [NSMutableDictionary new];

        for (OCTBootstrapPassNode *node in passNodes) {
            OCTBootstrapRelayState *state = self.relayStates[node.key];

            // A handshake begun on the network before a change holds no pass back.
            if (state && ! state.settled && ! state.oldNetwork) {
                settling++;
                perASN[node.asnKey] = @(perASN[node.asnKey].unsignedIntegerValue + 1);
            }
        }

        // Rule 10: offline, a connected relay may have frozen after its handshake; the new ones come from other ASNs.
        if (! confirmed) {
            for (NSString *asnKey in connectedASNs) {
                perASN[asnKey] = @(kMaxNewRelaysPerASN);
            }
        }

        NSUInteger budget = (settling >= kMaxNewRelays) ? 0 : kMaxNewRelays - settling;

        if (connectedHosts.count >= kEnoughRelays) {
            budget = confirmed ? 0 : MIN(budget, kOfflineNewRelays);
        }

        // Rule 10: offline beside kEnoughRelays connected, the relays a pass adds count no failure and never rest, so
        // such passes take them in turn, each from after the last one the pass before took that way.
        const BOOL beyondEnough = ! confirmed && (connectedHosts.count >= kEnoughRelays);
        const NSUInteger first = beyondEnough ? [self indexAfterKey:self.turnKey inNodes:passNodes] : 0;
        NSMutableArray<OCTBootstrapEndpoint *> *relays = [NSMutableArray new];

        for (NSUInteger i = 0; (i < passNodes.count) && (relays.count < budget); i++) {
            OCTBootstrapPassNode *node = passNodes[(first + i) % passNodes.count];

            if (! [self mayAddRelayOfNode:node fastOnly:fastOnly connected:connected perASN:perASN]) {
                continue;
            }

            OCTBootstrapRelayState *state = [self relayStateForKey:node.key];

            if (! state.settled || (state.restUntil > now)) {
                continue;
            }

            [relays addObject:[self addRelayOfNode:node
                                             state:state
                                            perASN:perASN
                                                at:now
                                      beyondEnough:beyondEnough
                                          fallback:NO]];

            if (beyondEnough) {
                self.turnKey = node.key;
            }
        }

        // Rule 11: offline, a pass never ends without a relay to try. When every one rests, the ones whose rest ends
        // first (in list order when they end together), within the caps; they keep their rest, and rest again from the
        // end of a handshake that does not connect, beside kEnoughRelays connected too: that hands the next pass to the
        // next ones (judgeRelaysWithConnected:at:).
        if (! confirmed && (settling == 0) && (relays.count == 0)) {
            NSMutableArray<OCTBootstrapPassNode *> *waiting = [NSMutableArray new];

            for (OCTBootstrapPassNode *node in passNodes) {
                OCTBootstrapRelayState *state = self.relayStates[node.key];

                if (state && (state.restUntil > now) &&
                    [self mayAddRelayOfNode:node fastOnly:fastOnly connected:connected perASN:perASN]) {
                    [waiting addObject:node];
                }
            }

            // A stable sort, so that list order holds among equal ends.
            NSArray<OCTBootstrapPassNode *> *byRestEnd = [waiting sortedArrayWithOptions:NSSortStable
                                                                          usingComparator:^NSComparisonResult (OCTBootstrapPassNode *a, OCTBootstrapPassNode *b) {
                const NSTimeInterval endA = self.relayStates[a.key].restUntil;
                const NSTimeInterval endB = self.relayStates[b.key].restUntil;
                return (endA < endB) ? NSOrderedAscending : ((endA > endB) ? NSOrderedDescending : NSOrderedSame);
            }];

            for (OCTBootstrapPassNode *node in byRestEnd) {
                if (relays.count >= kOfflineNewRelays) {
                    break;
                }

                if ([self mayAddRelayOfNode:node fastOnly:fastOnly connected:connected perASN:perASN]) {
                    [relays addObject:[self addRelayOfNode:node
                                                     state:self.relayStates[node.key]
                                                    perASN:perASN
                                                        at:now
                                              beyondEnough:NO
                                                  fallback:YES]];
                }
            }
        }

        return [[OCTBootstrapPass alloc] initWithUDPEndpoints:udp
                                               relayEndpoints:relays
                                                     fastOnly:fastOnly
                                              connectedRelays:connectedHosts.count
                                               settlingRelays:settling
                                                restingRelays:resting];
    }
}

- (void)forgetFailures
{
    @synchronized(self) {
        for (OCTBootstrapRelayState *state in self.relayStates.allValues) {
            // A relay in its handshake stays in it (rule 12): toxcore holds its key until it connects or times out.
            state.failedPasses = 0;
            state.restUntil = 0;
            // KHANDAQ (task 45, rule 58): the passes in a row count again from none.
            state.notResponding = NO;
        }
        self.startOverCount += 1;
    }
}

- (void)startOverOnNewNetwork:(BOOL)newNetwork
{
    @synchronized(self) {
        [self forgetFailures];
        self.turnKey = nil;

        if (! newNetwork) {
            return;
        }

        for (OCTBootstrapRelayState *state in self.relayStates.allValues) {
            if (! state.settled) {
                state.oldNetwork = YES;
            }
        }
    }
}

- (void)doubtConnectedRelaysAt:(NSTimeInterval)now
{
    @synchronized(self) {
        self.doubtUntil = MAX(self.doubtUntil, now + kReturnCheckTime);
    }
}

- (NSUInteger)startOvers
{
    @synchronized(self) {
        return self.startOverCount;
    }
}

- (NSUInteger)unansweredPassesOfKey:(NSString *)key
{
    @synchronized(self) {
        OCTBootstrapRelayState *state = self.relayStates[key.uppercaseString];

        return state.notResponding ? kFailedPassesBeforeRest : state.failedPasses;
    }
}

- (void)dropped:(NSArray<NSString *> *)keys
             ofNodes:(NSArray<OCTNode *> *)nodes
                  at:(NSTimeInterval)now
    startOversBefore:(NSUInteger)startOversBefore
{
    NSMutableSet<NSString *> *nodeKeys = [NSMutableSet new];

    for (OCTNode *node in nodes) {
        if (node.publicKey.length > 0) {
            [nodeKeys addObject:node.publicKey.uppercaseString];
        }
    }

    @synchronized(self) {
        // The passes started over on another thread while toxcore dropped them: that start over lifted every rest,
        // those of this drop too.
        if (self.startOverCount != startOversBefore) {
            return;
        }

        for (NSString *droppedKey in keys) {
            NSString *key = droppedKey.uppercaseString;

            if (! [nodeKeys containsObject:key]) {
                continue;
            }

            // Out of its handshake, so not waited for (rule 12), and resting as one that failed
            // kFailedPassesBeforeRest passes; `tries` stays, so its next add takes its next address (rule 2).
            OCTBootstrapRelayState *state = [self relayStateForKey:key];
            state.settled = YES;
            state.failedPasses = 0;
            state.restUntil = now + kRestTime;
            state.notResponding = YES;
        }
    }
}

#pragma mark -  Private

/// Rule 10: where a pass beside kEnoughRelays connected starts: after the relay of `key`, round the list; at its head
/// when the list has no such relay.
- (NSUInteger)indexAfterKey:(nullable NSString *)key inNodes:(NSArray<OCTBootstrapPassNode *> *)nodes
{
    for (NSUInteger i = 0; key && (i < nodes.count); i++) {
        if ([nodes[i].key isEqualToString:key]) {
            return (i + 1) % nodes.count;
        }
    }

    return 0;
}

/// Whether a pass may add the relay of `node` now, rests and handshakes aside: it has an endpoint, the pass takes its
/// node, toxcore has not connected it, and its ASN is within the cap.
- (BOOL)mayAddRelayOfNode:(OCTBootstrapPassNode *)node
                 fastOnly:(BOOL)fastOnly
                connected:(NSSet<NSString *> *)connected
                   perASN:(NSDictionary<NSString *, NSNumber *> *)perASN
{
    return (node.relay.count > 0) && (! fastOnly || node.first) && ! [connected containsObject:node.key] &&
           (perASN[node.asnKey].unsignedIntegerValue < kMaxNewRelaysPerASN);
}

/// The relay of `node` on its next endpoint (rule 2), counted against its ASN; it is in its handshake from now, on this
/// network. `beyondEnough`: a pass of rule 10 adds it, offline beside kEnoughRelays connected. `fallback`: rule 11
/// takes it while every relay rests.
- (OCTBootstrapEndpoint *)addRelayOfNode:(OCTBootstrapPassNode *)node
                                   state:(OCTBootstrapRelayState *)state
                                  perASN:(NSMutableDictionary<NSString *, NSNumber *> *)perASN
                                      at:(NSTimeInterval)now
                            beyondEnough:(BOOL)beyondEnough
                                fallback:(BOOL)fallback
{
    perASN[node.asnKey] = @(perASN[node.asnKey].unsignedIntegerValue + 1);
    OCTBootstrapEndpoint *endpoint = node.relay[state.tries % node.relay.count];
    state.tries++;
    state.addedAt = now;
    state.settled = NO;
    state.oldNetwork = NO;
    state.beyondEnough = beyondEnough;
    state.fallback = fallback;

    return endpoint;
}

/// The nodes of a pass in the order they are tried: a caller's, the fast set, the rest; each key once.
+ (NSArray<OCTBootstrapPassNode *> *)passNodesFromNodes:(NSArray<OCTNode *> *)nodes families:(OCTBootstrapFamilies)families
{
    NSMutableArray<OCTNode *> *own = [NSMutableArray new];
    NSMutableArray<OCTNode *> *fast = [NSMutableArray new];
    NSMutableArray<OCTNode *> *rest = [NSMutableArray new];

    for (OCTNode *node in nodes) {
        if (! node.tier) {
            [own addObject:node];
        }
        else if (node.isFast) {
            [fast addObject:node];
        }
        else {
            [rest addObject:node];
        }
    }

    NSMutableArray<NSMutableArray<OCTBootstrapPassNode *> *> *groups = [NSMutableArray new];
    NSMutableSet<NSString *> *keys = [NSMutableSet new];

    for (NSArray<OCTNode *> *group in @[own, fast, rest]) {
        NSMutableArray<OCTBootstrapPassNode *> *passGroup = [NSMutableArray new];

        for (OCTNode *node in group) {
            NSString *key = node.publicKey.uppercaseString;

            if ((key.length == 0) || [keys containsObject:key]) {
                continue;
            }
            [keys addObject:key];
            [passGroup addObject:[[OCTBootstrapPassNode alloc] initWithNode:node key:key families:families]];
        }
        [groups addObject:passGroup];
    }

    NSMutableArray<OCTBootstrapPassNode *> *fastNodes = groups[1];
    NSMutableArray<OCTBootstrapPassNode *> *restNodes = groups[2];

    if (fast.count == 0) {
        // Rule 9: a list without a fast set (an older or a user-supplied file) takes its first relays as one, in list
        // order, 2 of an ASN at most; a relay is a node with an endpoint the network routes now.
        NSMutableDictionary<NSString *, NSNumber *> *perASN = [NSMutableDictionary new];
        NSMutableArray<OCTBootstrapPassNode *> *others = [NSMutableArray new];

        for (OCTBootstrapPassNode *node in restNodes) {
            if ((fastNodes.count < kFallbackFastNodes) && (node.relay.count > 0) &&
                (perASN[node.asnKey].unsignedIntegerValue < kMaxNewRelaysPerASN)) {
                perASN[node.asnKey] = @(perASN[node.asnKey].unsignedIntegerValue + 1);
                node.first = YES;
                [fastNodes addObject:node];
            }
            else {
                [others addObject:node];
            }
        }
        [restNodes setArray:others];
    }

    NSMutableArray<OCTBootstrapPassNode *> *passNodes = [NSMutableArray new];

    for (NSArray<OCTBootstrapPassNode *> *group in groups) {
        [passNodes addObjectsFromArray:group];
    }

    return [passNodes copy];
}

/**
 * The hosts of the relays a tox_get_all_tcp_relays() report lists for our own connections: the "port=... ip=..."
 * lines under "FRS:". Those under "GRP:" are the group chats' own relays.
 */
+ (NSArray<NSString *> *)connectedHostsInReport:(nullable NSString *)report
{
    NSMutableArray<NSString *> *hosts = [NSMutableArray new];
    BOOL groupSection = NO;

    for (NSString *line in [report componentsSeparatedByString:@"\n"]) {
        if ([line hasPrefix:@"GRP:"]) {
            groupSection = YES;
            continue;
        }
        if ([line hasPrefix:@"FRS:"]) {
            groupSection = NO;
            continue;
        }
        if (groupSection || ! [line hasPrefix:@"port="]) {
            continue;
        }

        NSRange ipRange = [line rangeOfString:@" ip="];

        if (ipRange.location == NSNotFound) {
            continue;
        }

        NSString *host = OCTCanonicalIPLiteral([line substringFromIndex:NSMaxRange(ipRange)], NULL);

        if (host) {
            [hosts addObject:host];
        }
    }

    return [hosts copy];
}

+ (NSArray<OCTBootstrapRelayDiagnostics *> *)relayDiagnosticsInReport:(nullable NSString *)report
                                                                 nodes:(NSArray<OCTNode *> *)nodes
{
    NSMutableDictionary<NSString *, OCTNode *> *nodeByHost = [NSMutableDictionary new];

    for (OCTNode *node in nodes) {
        for (NSString *host in @[node.ipv4Host ?: @"", node.ipv6Host ?: @""]) {
            NSString *literal = OCTCanonicalIPLiteral(host, NULL);

            if (literal && ! nodeByHost[literal]) {
                nodeByHost[literal] = node;
            }
        }
    }

    // Each relay once, by its address and port, in the order of the report; where it is listed says who uses it.
    NSMutableArray<NSString *> *order = [NSMutableArray new];
    NSMutableDictionary<NSString *, NSString *> *hostByRelay = [NSMutableDictionary new];
    NSMutableDictionary<NSString *, NSNumber *> *portByRelay = [NSMutableDictionary new];
    NSMutableSet<NSString *> *usedByNode = [NSMutableSet new];
    NSMutableSet<NSString *> *usedByGroups = [NSMutableSet new];
    BOOL groupSection = NO;

    for (NSString *rawLine in [report componentsSeparatedByString:@"\n"]) {
        NSString *line = [rawLine stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];

        if ([line hasPrefix:@"GRP:"]) {
            groupSection = YES;
            continue;
        }
        if ([line hasPrefix:@"FRS:"]) {
            groupSection = NO;
            continue;
        }
        if (! [line hasPrefix:@"port="]) {
            continue;
        }

        // "port=%5d ip=%s" (TCP_connection.c): the port is padded with spaces, and an IPv6 address toxcore could not
        // print reads "<error in ipv6>", still a relay.
        NSRange ipRange = [line rangeOfString:@" ip="];

        if (ipRange.location == NSNotFound) {
            continue;
        }

        NSString *portText = [[line substringWithRange:NSMakeRange(5, ipRange.location - 5)]
                              stringByTrimmingCharactersInSet:[NSCharacterSet whitespaceCharacterSet]];
        NSString *ipText = [line substringFromIndex:NSMaxRange(ipRange)];
        NSString *host = OCTCanonicalIPLiteral(ipText, NULL) ?: ipText;
        const NSInteger port = portText.integerValue;

        if ((port <= 0) || (port > UINT16_MAX)) {
            continue;
        }

        NSString *relay = [NSString stringWithFormat:@"%@ %ld", host, (long)port];

        if (! hostByRelay[relay]) {
            [order addObject:relay];
            hostByRelay[relay] = host;
            portByRelay[relay] = @(port);
        }
        [(groupSection ? usedByGroups : usedByNode) addObject:relay];
    }

    NSMutableArray<OCTBootstrapRelayDiagnostics *> *relays = [NSMutableArray new];

    for (NSString *relay in order) {
        OCTNode *node = nodeByHost[hostByRelay[relay]];
        NSString *tier = node ? ([node.tier copy] ?: kOCTBootstrapTierOwn) : kOCTBootstrapTierUnlisted;

        [relays addObject:[[OCTBootstrapRelayDiagnostics alloc] initWithTier:tier
                                                                        port:(OCTToxPort)portByRelay[relay].unsignedIntegerValue
                                                                        fast:(node != nil) && node.isFast
                                                                        node:[usedByNode containsObject:relay]
                                                                      groups:[usedByGroups containsObject:relay]]];
    }

    return [relays copy];
}

/**
 * Judges the relays added before: connected, or failed once kSettleTime went by without it (rule 12). A relay that
 * failed kFailedPassesBeforeRest passes rests kRestTime. A handshake begun on the network before a change, and a relay
 * a pass of rule 10 added, end without a failure; a relay rule 11 took rests kRestTime again from the end of its
 * handshake, else every fallback pass would take the same ones until their rest is over. Returns how many rest now.
 */
- (NSUInteger)judgeRelaysWithConnected:(NSSet<NSString *> *)connected at:(NSTimeInterval)now
{
    NSUInteger resting = 0;

    for (NSString *key in self.relayStates) {
        OCTBootstrapRelayState *state = self.relayStates[key];

        if ([connected containsObject:key]) {
            state.settled = YES;
            state.failedPasses = 0;
            state.restUntil = 0;
            state.notResponding = NO;
        }
        else if (! state.settled && ((now - state.addedAt) >= kSettleTime)) {
            state.settled = YES;

            if (state.oldNetwork) {
                // It says nothing of this network.
            }
            else if (state.fallback) {
                // Rule 11: whatever the connected count, the new rest hands the fallback to the next ones.
                state.failedPasses = 0;
                state.restUntil = now + kRestTime;
                state.notResponding = YES;
            }
            else if (! state.beyondEnough) {
                // One a pass of rule 10 added counts none: toxcore may have closed it although it works
                // (kill_nonused_tcp).
                state.failedPasses++;

                if (state.failedPasses >= kFailedPassesBeforeRest) {
                    state.failedPasses = 0;
                    state.restUntil = now + kRestTime;
                    state.notResponding = YES;
                }
            }
        }

        if (state.restUntil > now) {
            resting++;
        }
    }

    return resting;
}

- (OCTBootstrapRelayState *)relayStateForKey:(NSString *)key
{
    OCTBootstrapRelayState *state = self.relayStates[key];

    if (! state) {
        state = [OCTBootstrapRelayState new];
        self.relayStates[key] = state;
    }

    return state;
}

@end

#pragma mark -  Diagnostics

@implementation OCTBootstrapRelayDiagnostics

- (instancetype)initWithTier:(NSString *)tier port:(OCTToxPort)port fast:(BOOL)fast node:(BOOL)node groups:(BOOL)groups
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _tier = [tier copy];
    _port = port;
    _fast = fast;
    _node = node;
    _groups = groups;

    return self;
}

@end

@implementation OCTBootstrapPassDiagnostics

- (instancetype)initWithDate:(NSDate *)date
                       clock:(NSTimeInterval)clock
                    fastOnly:(BOOL)fastOnly
                        took:(NSTimeInterval)took
                 udpAccepted:(NSUInteger)udpAccepted
                    udpTotal:(NSUInteger)udpTotal
                 relaysAdded:(NSUInteger)relaysAdded
                   connected:(NSUInteger)connected
                    settling:(NSUInteger)settling
                     resting:(NSUInteger)resting
{
    return [self initWithDate:date
                        clock:clock
                     fastOnly:fastOnly
                         took:took
                  udpAccepted:udpAccepted
                     udpTotal:udpTotal
                  relaysAdded:relaysAdded
                    connected:connected
                     settling:settling
                      resting:resting
                      dropped:-1
                  droppedKeys:@[]];
}

- (instancetype)initWithDate:(NSDate *)date
                       clock:(NSTimeInterval)clock
                    fastOnly:(BOOL)fastOnly
                        took:(NSTimeInterval)took
                 udpAccepted:(NSUInteger)udpAccepted
                    udpTotal:(NSUInteger)udpTotal
                 relaysAdded:(NSUInteger)relaysAdded
                   connected:(NSUInteger)connected
                    settling:(NSUInteger)settling
                     resting:(NSUInteger)resting
                     dropped:(NSInteger)dropped
                 droppedKeys:(NSArray<NSString *> *)droppedKeys
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _date = date;
    _clock = clock;
    _fastOnly = fastOnly;
    _took = took;
    _udpAccepted = udpAccepted;
    _udpTotal = udpTotal;
    _relaysAdded = relaysAdded;
    _connected = connected;
    _settling = settling;
    _resting = resting;
    _dropped = dropped;
    _droppedKeys = [droppedKeys copy];

    return self;
}

@end

@interface OCTBootstrapPassLog ()

@property (strong, nonatomic) NSMutableArray<OCTBootstrapPassDiagnostics *> *kept;

@end

@implementation OCTBootstrapPassLog

+ (NSUInteger)capacity
{
    return kPassLogCapacity;
}

- (instancetype)init
{
    self = [super init];

    if (! self) {
        return nil;
    }

    _kept = [NSMutableArray new];

    return self;
}

- (void)recordPass:(OCTBootstrapPassDiagnostics *)pass
{
    @synchronized(self) {
        [self.kept addObject:pass];

        if (self.kept.count > kPassLogCapacity) {
            [self.kept removeObjectsInRange:NSMakeRange(0, self.kept.count - kPassLogCapacity)];
        }
    }
}

- (NSArray<OCTBootstrapPassDiagnostics *> *)passes
{
    @synchronized(self) {
        return [self.kept copy];
    }
}

@end
