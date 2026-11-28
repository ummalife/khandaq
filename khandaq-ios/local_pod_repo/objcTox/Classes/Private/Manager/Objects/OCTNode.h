// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import <Foundation/Foundation.h>

#import "OCTToxConstants.h"

NS_ASSUME_NONNULL_BEGIN

@interface OCTNode : NSObject

@property (copy, nonatomic, readonly, nullable) NSString *ipv4Host;
@property (copy, nonatomic, readonly, nullable) NSString *ipv6Host;
/// The UDP port; 0 when the node takes no UDP bootstrap (it did not answer UDP at the scan).
@property (assign, nonatomic, readonly) OCTToxPort udpPort;
@property (copy, nonatomic, readonly) NSArray<NSNumber *> *tcpPorts;
@property (copy, nonatomic, readonly) NSString *publicKey;

/**
 * KHANDAQ (RU wave 1, docs/NETWORK.md "Bootstrap list, tiers and the fast set"): the node's tier in nodes.json,
 * "ru", "other" or "hosting"; nil for a node a caller added itself.
 */
@property (copy, nonatomic, readonly, nullable) NSString *tier;
/// The node's ASN in nodes.json; empty when it is not known, as for a node a caller added.
@property (copy, nonatomic, readonly) NSString *asn;
/// Whether the node is in the fast set of nodes.json.
@property (assign, nonatomic, readonly, getter = isFast) BOOL fast;

/**
 * A node a caller added: no tier, no ASN, not in the fast set.
 */
- (instancetype)initWithIpv4Host:(nullable NSString *)ipv4Host
                        ipv6Host:(nullable NSString *)ipv6Host
                         udpPort:(OCTToxPort)udpPort
                        tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                       publicKey:(NSString *)publicKey;

- (instancetype)initWithIpv4Host:(nullable NSString *)ipv4Host
                        ipv6Host:(nullable NSString *)ipv6Host
                         udpPort:(OCTToxPort)udpPort
                        tcpPorts:(NSArray<NSNumber *> *)tcpPorts
                       publicKey:(NSString *)publicKey
                            tier:(nullable NSString *)tier
                             asn:(nullable NSString *)asn
                            fast:(BOOL)fast NS_DESIGNATED_INITIALIZER;

- (instancetype)init NS_UNAVAILABLE;

- (BOOL)isEqual:(id)object;
- (NSUInteger)hash;

@end

NS_ASSUME_NONNULL_END
