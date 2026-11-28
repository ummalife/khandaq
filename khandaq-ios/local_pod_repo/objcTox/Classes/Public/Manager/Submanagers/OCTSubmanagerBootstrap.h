// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

NS_ASSUME_NONNULL_BEGIN

@protocol OCTSubmanagerBootstrap <NSObject>

/**
 * Add node to bootstrap with.
 *
 * This will NOT start bootstrapping. To start actual bootstrapping set all desired nodes
 * and call `bootstrap` method.
 *
 * KHANDAQ (RU wave 1): a host name is looked up off the tox queue, and the node joins the passes, before the nodes of
 * nodes.json, once it has addresses.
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
 * KHANDAQ (RU wave 1): another network, or the user asked to connect again. The relays that failed before get their
 * chance at once: none rests, and no handshake is waited for. Each relay keeps its place in its ports.
 */
- (void)forgetRelayFailures;

@end

NS_ASSUME_NONNULL_END
