// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

NS_ASSUME_NONNULL_BEGIN

/**
 * KHANDAQ (RU wave 1, C10): a relay toxcore reports connected, as "Copy diagnostics" tells it: by the tier and port of
 * its node, never by its address.
 */
@interface OCTBootstrapRelayDiagnostics : NSObject

/// The tier of its node in nodes.json (ru, other or hosting), "own" for a node the app added, "unlisted" for an
/// address of neither, such as a relay toxcore kept from an earlier session.
@property (copy, nonatomic, readonly) NSString *tier;
@property (assign, nonatomic, readonly) OCTToxPort port;
/// Its node is in the fast set of nodes.json.
@property (assign, nonatomic, readonly) BOOL fast;
/// Our node's own connections go through it.
@property (assign, nonatomic, readonly) BOOL node;
/// Group chats go through it.
@property (assign, nonatomic, readonly) BOOL groups;

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * KHANDAQ (RU wave 1, C10): one bootstrap pass, as "Copy diagnostics" tells it.
 */
@interface OCTBootstrapPassDiagnostics : NSObject

/// When it began.
@property (strong, nonatomic, readonly) NSDate *date;
/// When it began, in seconds on a clock that only goes forward, also while the device sleeps: for the gaps.
@property (assign, nonatomic, readonly) NSTimeInterval clock;
/// It took the fast set only.
@property (assign, nonatomic, readonly) BOOL fastOnly;
/// How long its calls to toxcore took, in seconds.
@property (assign, nonatomic, readonly) NSTimeInterval took;
/// The UDP bootstraps toxcore took, of those the pass made.
@property (assign, nonatomic, readonly) NSUInteger udpAccepted;
@property (assign, nonatomic, readonly) NSUInteger udpTotal;
/// The relays it added.
@property (assign, nonatomic, readonly) NSUInteger relaysAdded;
/// The relays connected, still in their handshake, and resting when it began.
@property (assign, nonatomic, readonly) NSUInteger connected;
@property (assign, nonatomic, readonly) NSUInteger settling;
@property (assign, nonatomic, readonly) NSUInteger resting;
/// KHANDAQ (wave 2, C2, docs/NETWORK.md rule 16): how many relays toxcore dropped for stalling when it began; -1 for a
/// pass that asked for no drop, our node being online.
@property (assign, nonatomic, readonly) NSInteger dropped;
/// The first 8 digits of the key of each relay it dropped, as the logs name keys: never a whole key.
@property (copy, nonatomic, readonly) NSArray<NSString *> *droppedKeys;

- (instancetype)init NS_UNAVAILABLE;

@end

/**
 * KHANDAQ (RU wave 1, C5): how a bootstrap pass goes, as the app's restricted-network mode decides it.
 */
typedef NS_ENUM(NSInteger, OCTBootstrapPace) {
    /// As asked.
    OCTBootstrapPaceFull,
    /// The fast set of nodes.json only, whatever was asked.
    OCTBootstrapPaceFastOnly,
    /// No pass now.
    OCTBootstrapPaceSkip,
};

/**
 * KHANDAQ (task 45, docs/NETWORK.md rules 57 and 58): what the lookups of the address of a node the app added came to.
 */
typedef NS_ENUM(NSInteger, OCTOwnNodeLookup) {
    /// An IP address, or a name whose last lookup found an address.
    OCTOwnNodeLookupFound,
    /// A name no lookup of which found anything yet, or none ended yet: not looked up through a proxy either.
    OCTOwnNodeLookupPending,
    /// A name whose last lookup found nothing.
    OCTOwnNodeLookupNotFound,
};

/**
 * KHANDAQ (task 45, docs/NETWORK.md rule 58): what the passes know of a node the app added, from which the app tells
 * its state: never its address.
 */
@interface OCTOwnNodeReport : NSObject

@property (assign, nonatomic, readonly) OCTOwnNodeLookup lookup;
/// toxcore reports a relay at one of its addresses connected for our own connections.
@property (assign, nonatomic, readonly) BOOL connected;
/// How many passes in a row took the relay of its key without its connecting, since it last connected or the passes
/// started over.
@property (assign, nonatomic, readonly) NSUInteger unanswered;

- (instancetype)init NS_UNAVAILABLE;

@end

@protocol OCTSubmanagerBootstrap <NSObject>

/**
 * KHANDAQ (RU wave 1, C5): asked on the tox queue before every pass, of the loop, of the offline timer and of a
 * burst, with the relays toxcore reports connected for our own connections: how the pass goes. Nil: as asked.
 */
@property (copy, atomic, nullable) OCTBootstrapPace (^passPace)(NSInteger connectedRelays);

/**
 * Add node to bootstrap with.
 *
 * This will NOT start bootstrapping. To start actual bootstrapping set all desired nodes
 * and call `bootstrap` method.
 *
 * KHANDAQ (RU wave 1): a host name is looked up off the tox queue, and the node joins the passes, before the nodes of
 * nodes.json, once it has addresses. KHANDAQ (task 45, docs/NETWORK.md rules 54 and 57): the nodes of the person's
 * own, from the next pass. A name, in either field, is looked up when a pass needs it, for both families, and again
 * 30 minutes after it was found and on another network; a pass never waits for it, and through a proxy no name is
 * looked up and none is used. The logs never give the address of such a node.
 *
 * @param ipv4Host IPv4 hostname or an IP address of the node.
 * @param ipv6Host IPv6 hostname or an IP address of the node.
 * @param udpPort The port on the host on which the bootstrap Tox instance is listening.
 * @param tcpPorts NSNumbers with OCTToxPorts on which the TCP relay is listening.
 * @param publicKey Public key of the node (of kOCTToxPublicKeyLength length).
 */
- (void)addNodeWithIpv4Host:(nullable NSString *)ipv4Host
                   ipv6Host:(nullable NSString *)ipv6Host
                    udpPort:(OCTToxPort)udpPort
                   tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                  publicKey:(NSString *)publicKey;

/**
 * Add nodes from https://nodes.tox.chat/. objcTox is trying to keep this list up to date.
 * You can check all nodes and update date in nodes.json file.
 *
 * This will NOT start bootstrapping. To start actual bootstrapping set all desired nodes
 * and call `bootstrap` method.
 */
- (void)addPredefinedNodes;

/**
 * KHANDAQ (task 45, docs/NETWORK.md rule 54): forgets every node added with
 * addNodeWithIpv4Host:ipv6Host:udpPort:tcpPorts:publicKey:, so that the app adds the person's list again after a
 * change: the next pass takes what is added then.
 */
- (void)removeAddedNodes;

/**
 * You HAVE TO call this method on startup to connect to Tox network.
 *
 * Before calling this method add nodes to bootstrap with.
 *
 * After calling this method
 * - if manager wasn't connected before it will start bootstrapping immediately.
 * - if it was connected before, it will wait 10 to connect to existing nodes
 *   before starting actually bootstrapping.
 *
 * When bootstrapping, submanager runs a pass about every 3 seconds (±30 %) until it is connected. KHANDAQ (RU wave 1):
 * a pass follows docs/NETWORK.md, "Bootstrap list, tiers and the fast set" (OCTBootstrapPlanner): the nodes in list
 * order, the fast set first, at most 6 new TCP relays a pass and 2 of one ASN, each relay on the next of its ports,
 * a relay that failed 2 passes resting 5 minutes, and UDP to the ru and other nodes and to 2 hosting nodes.
 */
- (void)bootstrap;

/**
 * Re-bootstrap immediately after a network path change (VPN, Wi-Fi/cellular switch).
 * Uses shorter iteration intervals and full UDP+TCP bootstrap even if self appears connected.
 */
- (void)rebootstrapOnNetworkChange;

/**
 * KHANDAQ (#H4): a pass at once, to shorten first-connect after an update. KHANDAQ (RU wave 1, rule 9): the pass takes
 * the fast set of nodes.json, IP literals only, in place of the hand-picked nodes and host names it took before;
 * the caps and rests of a pass apply to it. Safe to call at cold launch; it runs on the tox queue.
 */
- (void)performKhandaqBootstrapBurst;

/**
 * KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): the app in front, a push wake or a background fetch while our node is
 * offline, at most once per 5 minutes. The relays that failed before get their chance at once: none rests, and the
 * failed passes count from nothing. Each relay keeps its place in its ports, one still in its handshake stays in it, as
 * toxcore holds its key and would drop another add of it (rule 12), and the passes beside 3 connected relays keep
 * their turn (rule 10). KHANDAQ (wave 2, C2, rule 19): toxcore forgets the stalls of the relays too, on the tox queue
 * (OCTTox forgetTCPRelayStalls).
 */
- (void)forgetRelayFailures;

/**
 * KHANDAQ (RU wave 1, docs/NETWORK.md rule 13): another network, or the user asked to connect again. As
 * forgetRelayFailures, every time, and the passes beside 3 connected relays start their turn at the head of the list.
 * KHANDAQ (wave 2, C2, rule 19): toxcore forgets the stalls of the relays every time, on the tox queue.
 *
 * @param newNetwork Another network: a relay still in its handshake stays in it, but no longer holds a pass back, and
 *        its end counts no failure.
 */
- (void)startRelaysOverOnNewNetwork:(BOOL)newNetwork NS_SWIFT_NAME(startRelaysOver(onNewNetwork:));

/**
 * KHANDAQ (iOS return to the network, docs/NETWORK.md rule 67): the app came back to the screen after more than 30 s,
 * our node online or not. The relays toxcore lists connected may have died with their connections while the app was
 * suspended or the device slept, and toxcore's word that our node is online is as old. toxcore forgets the stalls of
 * the relays and pings each connected one at its next turn, on the tox queue (OCTTox forgetTCPRelayStalls), and for
 * the next 15 s on toxcore's clock a pass plans as offline whatever our node's status (OCTBootstrapPlanner): 3
 * connected relays let it add up to 2, of ASNs none of them is in. No pass drops by it, and it runs none itself.
 */
- (void)checkRelaysAfterReturn;

/**
 * KHANDAQ (RU wave 1, for the log of a push wake): the relays toxcore lists for our own connections, and how
 * tox_iterate has run (OCTTox iterateTimes). No address. It reads toxcore on the tox queue; `completion` runs on the
 * main queue.
 */
- (void)collectWakeDiagnostics:(void (^)(NSInteger relays, OCTToxIterateTimes iterate))completion;

/**
 * KHANDAQ (RU wave 1, C10): what "Copy diagnostics" says of the bootstrap: every relay toxcore reports connected, once,
 * and the last passes, the oldest first. It reads toxcore on the tox queue; `completion` runs on the main queue.
 */
- (void)collectDiagnostics:(void (^)(NSArray<OCTBootstrapRelayDiagnostics *> *relays,
                                     NSArray<OCTBootstrapPassDiagnostics *> *passes))completion;

/**
 * KHANDAQ (task 45, docs/NETWORK.md rule 58): what the passes know of each node added with
 * addNodeWithIpv4Host:ipv6Host:udpPort:tcpPorts:publicKey:, in the order they were added. It reads toxcore on the tox
 * queue and looks no name up; `completion` runs on the main queue.
 */
- (void)collectOwnNodeReports:(void (^)(NSArray<OCTOwnNodeReport *> *reports))completion;

@end

NS_ASSUME_NONNULL_END
