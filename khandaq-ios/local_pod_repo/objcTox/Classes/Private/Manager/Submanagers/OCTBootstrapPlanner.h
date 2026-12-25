// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"
#import "OCTSubmanagerBootstrap.h"

@class OCTNode;

NS_ASSUME_NONNULL_BEGIN

/// The tiers of nodes.json, which are also its order; "own" is a node a caller added (OCTNode.tier nil).
extern NSString *const kOCTBootstrapTierRu;
extern NSString *const kOCTBootstrapTierOther;
extern NSString *const kOCTBootstrapTierHosting;
extern NSString *const kOCTBootstrapTierOwn;
/// The tier "Copy diagnostics" gives a relay at an address of no node it knows.
extern NSString *const kOCTBootstrapTierUnlisted;
/// KHANDAQ (task 45, docs/NETWORK.md rule 59): what the logs call a node of the person's own: "custom:<port>" for an
/// address of it, "custom" for its key.
extern NSString *const kOCTBootstrapOwnLogName;

/// The address families a pass uses (rule 7), by what the network routes now.
typedef NS_ENUM(NSInteger, OCTBootstrapFamilies) {
    /// No IPv6: each node's IPv4 address, and a node without one waits.
    OCTBootstrapFamiliesOnlyV4,
    /// Both: each node's IPv4 address, and its IPv6 one too for the ru and other nodes and a caller's, or alone for a
    /// node without IPv4.
    OCTBootstrapFamiliesBoth,
    /// IPv6 and no IPv4 route (IPv6-only, NAT64 most likely, as App Review uses): every node's IPv6 address, hosting
    /// ones too, as toxcore takes literals and synthesizes no NAT64 address; an IPv4 address has no route, so a node
    /// without IPv6 waits.
    OCTBootstrapFamiliesOnlyV6,
    /// Through a proxy, SOCKS5 or HTTP, whatever the network: each node's IPv4 address, and its IPv6 one only for a node
    /// without IPv4, as on the desktop and Android: toxcore writes an IPv6 target into an HTTP CONNECT without brackets,
    /// and a SOCKS5 proxy reaches IPv6 only when it has IPv6 itself.
    OCTBootstrapFamiliesProxied,
};

/**
 * An address and port of a node, as toxcore takes them: the host is always an IP literal.
 */
@interface OCTBootstrapEndpoint : NSObject

@property (copy, nonatomic, readonly) NSString *host;
@property (assign, nonatomic, readonly) OCTToxPort port;
@property (copy, nonatomic, readonly) NSString *publicKey;
@property (copy, nonatomic, readonly) NSString *tier;
/// "95.181.230.108:3389", "[2a03:c980:db:5d::]:3389".
@property (copy, nonatomic, readonly) NSString *address;
/// KHANDAQ (task 45, docs/NETWORK.md rule 59): what the logs say of it: its address, but "custom:<port>" for a node a
/// caller added: the logs never name a node of the person's own.
@property (copy, nonatomic, readonly) NSString *logAddress;

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * The calls of one pass: UDP bootstrap first, then the TCP relays to add.
 */
@interface OCTBootstrapPass : NSObject

@property (copy, nonatomic, readonly) NSArray<OCTBootstrapEndpoint *> *udpEndpoints;
@property (copy, nonatomic, readonly) NSArray<OCTBootstrapEndpoint *> *relayEndpoints;
/// The addresses of udpEndpoints and of relayEndpoints, in the same order.
@property (copy, nonatomic, readonly) NSArray<NSString *> *udpAddresses;
@property (copy, nonatomic, readonly) NSArray<NSString *> *relayAddresses;
/// The pass took the fast set and the nodes a caller added only.
@property (assign, nonatomic, readonly) BOOL fastOnly;
/// The relays toxcore reported connected when the pass began, of the list or not.
@property (assign, nonatomic, readonly) NSUInteger connectedRelays;
/// The relays still in their handshake when the pass began, those begun on the network before a change left out: the
/// ones that count against its caps.
@property (assign, nonatomic, readonly) NSUInteger settlingRelays;
/// The relays resting when the pass began (rule 5).
@property (assign, nonatomic, readonly) NSUInteger restingRelays;

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * KHANDAQ (RU wave 1): what a bootstrap pass hands to toxcore, by the contract in docs/NETWORK.md, "Bootstrap list,
 * tiers and the fast set". It makes no toxcore calls, so every rule is tested on its own; OCTSubmanagerBootstrapImpl
 * feeds it the nodes and toxcore's relay report, and makes the calls it returns. The same rules as Android's
 * BootstrapPlanner:
 *
 * 1. Relays in list order: the nodes a caller added, then the fast set, then the rest of nodes.json.
 * 2. A relay that is not connected takes tcp_ports[n % len] on the n-th pass that adds it, n counted per relay:
 *    toxcore keeps the first address added for a key, so a pass adds each key once, and a relay the caps leave out
 *    of a pass keeps its turn. A node without TCP ports is never a relay.
 * 3. At most 6 new relays a pass and 2 of one ASN; a node without an ASN is an ASN of its own. Relays still in their
 *    handshake (rule 12) count against both, so passes close together never have more than 6 handshakes going; those
 *    begun on the network before a change do not (startOverOnNewNetwork:).
 * 4. ±30 % jitter on the timing of a pass: +jitteredInterval:.
 * 5. A relay that failed 2 passes rests 5 minutes.
 * 6. UDP bootstrap to the ru and other nodes (and a caller's) first, and to at most 2 hosting nodes a pass, in turn.
 * 7. Both address families for the ru and other nodes (and a caller's): UDP to both, and a relay's families
 *    alternate from one add to the next, so that its addresses and ports all come in turn. IPv6 only while the
 *    device has a global IPv6 address; on a network without an IPv4 route, every node's IPv6 address only
 *    (OCTBootstrapFamiliesOnlyV6); through a proxy, each node's IPv4 address, and its IPv6 one only for a node without
 *    IPv4 (OCTBootstrapFamiliesProxied).
 * 8. Only IP literals: nodesFromJSONData: drops a host name, and a caller's name is looked up off the tox queue.
 * 9. The fast set comes first; a list without one takes its first 8 relays, 2 of an ASN at most, as one.
 *
 * Liveness, so that a client never stops trying:
 *
 * 10. No new relay while toxcore has 3 connected, but only while our node itself is online: toxcore keeps that many
 *     relays it does not use (RECOMMENDED_FRIEND_TCP_CONNECTIONS) and closes the others 10 s after they connect.
 *     Offline, "connected" proves nothing: a relay can finish its handshake and freeze, and toxcore reconnects it to
 *     the same address. So offline, 3 connected relays still let a pass add up to 2, and no pass adds a relay of an
 *     ASN a connected relay belongs to. A relay such a pass adds counts no failure, as toxcore may close it so although
 *     it works (kill_nonused_tcp); since it never rests, such passes take the relays in turn, each from after the last
 *     one the pass before took that way, round the list, so that one blocked pair cannot hold them all. KHANDAQ (iOS
 *     return to the network, rule 67): for 15 s after a return to the screen, online counts as offline here and in
 *     rule 11 (doubtConnectedRelaysAt:).
 * 11. Offline, a pass never ends without a relay to try: when every relay rests, it takes the 1 or 2 whose rest ends
 *     first, within the ASN cap. They keep their rest, and one that ends without connecting rests again from then,
 *     whatever the connected count: a new rest is what hands the fallback to the next ones.
 * 12. A relay is in its handshake for 15 s after it was added: neither added again nor judged failed. toxcore gives
 *     one that never connected 10 s (TCP_CONNECTION_TIMEOUT, in whole seconds, checked on a later iteration) and
 *     silently drops an add of a key it still holds. The clock must be toxcore's: one that stops while the device
 *     sleeps.
 *
 * KHANDAQ (wave 2, C2, rule 17): a relay toxcore dropped for stalling rests 5 minutes, as one that failed 2 passes, and
 * no pass waits for it (dropped:ofNodes:at:startOversBefore:), unless the passes started over meanwhile.
 *
 * Thread safe: a pass may be planned on the tox queue while the main thread forgets failures.
 */
@interface OCTBootstrapPlanner : NSObject

/**
 * The nodes of nodes.json in list order, nil when the data is not such a list. A node keeps only IP literals; it
 * takes no UDP when it did not answer UDP at the scan, and no relay without TCP ports; a node with neither is left
 * out, as is one never seen online (last_ping 0).
 */
+ (nullable NSArray<OCTNode *> *)nodesFromJSONData:(NSData *)data;

/**
 * The address in the form inet_ntop gives (RFC 5952 for IPv6), brackets taken off; nil for anything that is not an
 * IPv4 or IPv6 literal, such as a host name.
 */
+ (nullable NSString *)canonicalIPLiteral:(NSString *)host;

/**
 * Rule 4: the interval with ±30 % jitter. `unit` is in [0, 1]: 0 gives 70 % of the interval, 0.5 the interval itself,
 * 1 gives 130 %.
 */
+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval unit:(double)unit;

/// The interval with ±30 % jitter, drawn at random.
+ (NSTimeInterval)jitteredInterval:(NSTimeInterval)interval;

/**
 * The calls of one pass; remembers the relays it adds, to judge them on a later pass.
 *
 * @param nodes The nodes a caller added and those of nodesFromJSONData:, in list order.
 * @param report OCTTox connectedTCPRelaysReport; nil when toxcore could not say.
 * @param now Seconds on toxcore's clock (rule 12), which counts the device's sleep (rule 65).
 * @param fastOnly The fast set and the nodes a caller added only.
 * @param families The address families the network routes now.
 * @param online Our node's own connection status is not none (rules 10 and 11); for 15 s after
 *        doubtConnectedRelaysAt: a pass plans as offline all the same.
 */
- (OCTBootstrapPass *)planPassWithNodes:(NSArray<OCTNode *> *)nodes
                           relaysReport:(nullable NSString *)report
                                     at:(NSTimeInterval)now
                               fastOnly:(BOOL)fastOnly
                               families:(OCTBootstrapFamilies)families
                                 online:(BOOL)online;

/**
 * The app in front, a push wake or a background fetch (docs/NETWORK.md rule 13, at most once per 5 minutes): what
 * failed before may work now, so nothing rests and the failed passes count from nothing. Each relay keeps its place in
 * its ports, a relay in its handshake stays in it, as toxcore still holds its key and would drop an add of it
 * (rule 12), and the passes of rule 10 keep their turn. KHANDAQ (wave 2, C2): it counts a start over (startOvers).
 */
- (void)forgetFailures;

/**
 * Another network, or the user asked to connect again (docs/NETWORK.md rule 13): as forgetFailures, and the passes of
 * rule 10 start their turn at the head of the list again.
 *
 * @param newNetwork Another network: a relay in its handshake stays in it (rule 12), but no longer counts against the
 *        caps of a pass (rule 3), nor as a failure once its 15 s are over; it says nothing of this network.
 */
- (void)startOverOnNewNetwork:(BOOL)newNetwork;

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 67): back on the screen after more than 30 s, toxcore's
 * word that our node is online is as old as the time away, and the relays it lists connected may have died with their
 * connections while the app was suspended or the device slept; toxcore pings each of them at its next turn. For 15 s
 * from `now`, on the clock of the passes, a pass plans as offline whatever `online` says (rules 10 and 11): 3 connected
 * relays let it add up to 2, of ASNs none of them is in, in turn. What a pass drops is the submanager's to decide.
 */
- (void)doubtConnectedRelaysAt:(NSTimeInterval)now;

/**
 * KHANDAQ (wave 2, C2, docs/NETWORK.md rule 19): how many times the passes started over so far, by forgetFailures and
 * by startOverOnNewNetwork:, which runs it. A pass reads it before toxcore drops (dropped:ofNodes:at:startOversBefore:).
 */
- (NSUInteger)startOvers;

/**
 * KHANDAQ (wave 2, C2, docs/NETWORK.md rule 17): the relays toxcore dropped for stalling (OCTTox dropStalledTCPRelays),
 * by their keys, at `now` on the clock of the passes. The relay of each node of `nodes` among them rests 5 minutes from
 * then, as one that failed 2 passes, with its failures before forgotten, and no pass waits for it (rule 12): toxcore
 * holds it no more, so it is neither in its handshake nor connected. Its next add takes its next address (rule 2). A
 * key of no node, a relay toxcore took from a friend, does not rest: no pass adds it.
 *
 * @param nodes The nodes of the pass, as planPassWithNodes: takes them.
 * @param startOversBefore startOvers before toxcore was asked to drop them: should the passes have started over since,
 *        on another thread, none of them rests, as that start over lifted every rest.
 */
- (void)dropped:(NSArray<NSString *> *)keys
             ofNodes:(NSArray<OCTNode *> *)nodes
                  at:(NSTimeInterval)now
    startOversBefore:(NSUInteger)startOversBefore;

/**
 * KHANDAQ (RU wave 1, C10): every relay of a tox_get_all_tcp_relays() report, once, in the order toxcore gives them,
 * by the tier and fast-set place of the node its address belongs to. toxcore lists a relay under our node's own
 * connections ("FRS:") and again under every group chat that uses it ("GRP:").
 *
 * @param nodes The nodes a caller added and those of nodesFromJSONData:.
 */
+ (NSArray<OCTBootstrapRelayDiagnostics *> *)relayDiagnosticsInReport:(nullable NSString *)report
                                                                 nodes:(NSArray<OCTNode *> *)nodes;

/**
 * The hosts of the relays a tox_get_all_tcp_relays() report lists for our own connections, those under "FRS:": the
 * relays whose handshake completed.
 */
+ (NSArray<NSString *> *)connectedHostsInReport:(nullable NSString *)report;

/**
 * KHANDAQ (task 45, docs/NETWORK.md rule 58): how many passes in a row took the relay of the key without its
 * connecting, since it last connected or the passes started over: 2 once it rested for it, or for being dropped by
 * toxcore for stalling. 0 for a key no pass added.
 */
- (NSUInteger)unansweredPassesOfKey:(NSString *)key;

@end

@interface OCTBootstrapRelayDiagnostics ()

- (instancetype)initWithTier:(NSString *)tier port:(OCTToxPort)port fast:(BOOL)fast node:(BOOL)node groups:(BOOL)groups;

@end

@interface OCTBootstrapPassDiagnostics ()

- (instancetype)initWithDate:(NSDate *)date
                       clock:(NSTimeInterval)clock
                    fastOnly:(BOOL)fastOnly
                        took:(NSTimeInterval)took
                 udpAccepted:(NSUInteger)udpAccepted
                    udpTotal:(NSUInteger)udpTotal
                 relaysAdded:(NSUInteger)relaysAdded
                   connected:(NSUInteger)connected
                    settling:(NSUInteger)settling
                     resting:(NSUInteger)resting;

/// KHANDAQ (wave 2, C2): with what the drop of the relays that keep stalling gave (dropped -1: no drop was asked).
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
                 droppedKeys:(NSArray<NSString *> *)droppedKeys;

@end

/**
 * KHANDAQ (RU wave 1, C10): the last bootstrap passes, for "Copy diagnostics": enough of them to see how they are
 * paced. Thread safe: passes run on the tox queue, and diagnostics are read from it too.
 */
@interface OCTBootstrapPassLog : NSObject

/// How many passes it keeps.
@property (class, nonatomic, readonly) NSUInteger capacity;

- (void)recordPass:(OCTBootstrapPassDiagnostics *)pass;

/// The passes kept, the oldest first.
- (NSArray<OCTBootstrapPassDiagnostics *> *)passes;

@end

NS_ASSUME_NONNULL_END
