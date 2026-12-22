// This Source Code Form is subject to the terms of the Mozilla Public
// License, v. 2.0. If a copy of the MPL was not distributed with this
// file, You can obtain one at http://mozilla.org/MPL/2.0/.

#import "OCTSubmanagerBootstrap.h"
#import "OCTSubmanagerProtocol.h"

@interface OCTSubmanagerBootstrapImpl : NSObject <OCTSubmanagerBootstrap, OCTSubmanagerProtocol>

/// KHANDAQ (NET-04, docs/NETWORK.md rule 7): toxcore runs with an IPv6 socket (Use IPv6, OCTToxOptions.ipv6Enabled).
/// Off, a pass hands it IPv4 addresses alone, as the desktop and Android do. YES until the manager sets it, before its
/// first pass.
@property (assign, atomic) BOOL ipv6Enabled;

/// KHANDAQ (docs/NETWORK.md rule 7): toxcore goes through a proxy, SOCKS5 or HTTP (OCTToxOptions.proxyType). A pass
/// then hands it each node's IPv4 address, and its IPv6 one only for a node without IPv4. NO until the manager sets it,
/// before its first pass.
@property (assign, atomic) BOOL proxied;

/// KHANDAQ (NET-02, docs/NETWORK.md rule 48): the manager holds the network (a proxy switched on that cannot be used):
/// no pass runs, whatever asks for one. NO until the manager sets it, before its first pass.
@property (assign, atomic) BOOL networkHeld;

/// KHANDAQ (task 45, OCTManagerConfiguration ownNodesOnly): the person enters the network through their own nodes
/// only. A pass takes the nodes the app added (addNodeWithIpv4Host:ipv6Host:udpPort:tcpPorts:publicKey:) alone and
/// never reads nodes.json; addPredefinedNodes and performKhandaqBootstrapBurst, whose nodes are those of nodes.json, do
/// nothing. NO until the manager sets it, before its first pass.
@property (assign, atomic) BOOL ownNodesOnly;

@end
