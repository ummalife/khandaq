/*
    Copyright © 2026 by The Khandaq Project

    This file is part of Khandaq, a Qt-based graphical interface for Tox.

    Khandaq is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Khandaq is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with Khandaq.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "bootstrapplanner.h"

#include <QHostAddress>
#include <QSet>

#include <algorithm>
#include <cmath>

constexpr int BootstrapPlanner::relaysPerPass;
constexpr int BootstrapPlanner::relaysPerNetwork;
constexpr int BootstrapPlanner::hostingUdpPerPass;
constexpr int BootstrapPlanner::failedPassesBeforeRest;
constexpr qint64 BootstrapPlanner::restMs;
constexpr qint64 BootstrapPlanner::handshakeMs;
constexpr int BootstrapPlanner::fastSetSize;
constexpr qint64 BootstrapPlanner::offlinePassMs;
constexpr int BootstrapPlanner::jitterPercent;

namespace {
/**
 * The address as toxcore reads it without asking DNS, when it is an IP literal of the family; empty
 * for a name, for another family and for none.
 */
QString literal(const QString& address, QAbstractSocket::NetworkLayerProtocol family)
{
    if (address.isEmpty()) {
        return QString();
    }
    const QHostAddress parsed(address);
    if (parsed.isNull() || parsed.protocol() != family) {
        return QString();
    }
    return parsed.toString();
}

QString ipv4Of(const DhtServer& node)
{
    return literal(node.ipv4, QAbstractSocket::IPv4Protocol);
}

QString ipv6Of(const DhtServer& node)
{
    return literal(node.ipv6, QAbstractSocket::IPv6Protocol);
}

/** The network a node counts for in the caps: its ASN, or the node alone when it names none. */
QString networkOf(const DhtServer& node)
{
    return node.asn != 0 ? QStringLiteral("as") + QString::number(node.asn)
                         : QStringLiteral("key ") + node.publicKey.toString();
}

bool isAt(const QString& listed, const QHostAddress& host)
{
    return !listed.isEmpty() && QHostAddress(listed) == host;
}

BootstrapPlanner::Target targetOf(const DhtServer& node, const QString& host, quint16 port,
                                  bool ipv6)
{
    BootstrapPlanner::Target target;
    target.host = host;
    target.port = port;
    target.publicKey = node.publicKey;
    target.tier = node.tier;
    target.asn = node.asn;
    target.ipv6 = ipv6;
    return target;
}

/**
 * Where the attempt-th attempt reaches a relay. A node of the ru or other tier uses both its
 * families, one after the other; a hosting node keeps to IPv4, or to IPv6 when it has no IPv4.
 */
bool relayTarget(const DhtServer& node, int attempt, bool ipv6, BootstrapPlanner::Target* target)
{
    if (node.tcpPorts.empty()) {
        return false;
    }
    const QString v4 = ipv4Of(node);
    const QString v6 = ipv6 ? ipv6Of(node) : QString();
    struct Address
    {
        QString host;
        bool ipv6;
    };
    std::vector<Address> addresses;
    if (!v4.isEmpty()) {
        addresses.push_back({v4, false});
    }
    if (!v6.isEmpty() && (addresses.empty() || node.tier != DhtServer::Tier::Hosting)) {
        addresses.push_back({v6, true});
    }
    if (addresses.empty()) {
        return false;
    }
    const size_t n = static_cast<size_t>(std::max(0, attempt));
    const Address& address = addresses[n % addresses.size()];
    const quint16 port = node.tcpPorts[(n / addresses.size()) % node.tcpPorts.size()];
    *target = targetOf(node, address.host, port, address.ipv6);
    return true;
}

/** The nodes by tier, list order within one, with those of the fast set apart from the others. */
void splitFastSet(const QList<DhtServer>& nodes, std::vector<const DhtServer*>* fast,
                  std::vector<const DhtServer*>* others)
{
    std::vector<const DhtServer*> byTier;
    byTier.reserve(static_cast<size_t>(nodes.size()));
    for (const DhtServer& node : nodes) {
        byTier.push_back(&node);
    }
    std::stable_sort(byTier.begin(), byTier.end(),
                     [](const DhtServer* a, const DhtServer* b) { return a->tier < b->tier; });
    const bool marked = std::any_of(byTier.cbegin(), byTier.cend(),
                                    [](const DhtServer* node) { return node->fast; });
    QHash<QString, int> perNetwork;
    for (const DhtServer* const node : byTier) {
        bool inFastSet = node->fast;
        if (!marked) {
            const QString network = networkOf(*node);
            inFastSet = static_cast<int>(fast->size()) < BootstrapPlanner::fastSetSize
                        && BootstrapPlanner::isRelay(*node) && !ipv4Of(*node).isEmpty()
                        && perNetwork.value(network) < BootstrapPlanner::relaysPerNetwork;
            if (inFastSet) {
                ++perNetwork[network];
            }
        }
        (inFastSet ? fast : others)->push_back(node);
    }
}
} // namespace

bool BootstrapPlanner::isRelay(const DhtServer& node)
{
    return node.statusTcp && !node.tcpPorts.empty();
}

std::vector<const DhtServer*> BootstrapPlanner::ordered(const QList<DhtServer>& nodes)
{
    std::vector<const DhtServer*> fast;
    std::vector<const DhtServer*> others;
    splitFastSet(nodes, &fast, &others);
    fast.insert(fast.end(), others.cbegin(), others.cend());
    return fast;
}

std::vector<const DhtServer*> BootstrapPlanner::fastSet(const QList<DhtServer>& nodes)
{
    std::vector<const DhtServer*> fast;
    std::vector<const DhtServer*> others;
    splitFastSet(nodes, &fast, &others);
    return fast;
}

const DhtServer* BootstrapPlanner::nodeOf(const QList<DhtServer>& nodes, const Link& link)
{
    const QHostAddress host(link.host);
    if (host.isNull()) {
        return nullptr;
    }
    const DhtServer* found = nullptr;
    for (const DhtServer& node : nodes) {
        if (!isAt(node.ipv4, host) && !isAt(node.ipv6, host)) {
            continue;
        }
        // Two nodes on one host: the one that listens on the port.
        if (std::find(node.tcpPorts.cbegin(), node.tcpPorts.cend(), link.port)
            != node.tcpPorts.cend()) {
            return &node;
        }
        if (!found) {
            found = &node;
        }
    }
    return found;
}

qint64 BootstrapPlanner::nextPassMs(double uniform)
{
    const double within = std::min(1.0, std::max(0.0, uniform));
    const double factor = 1.0 + (within * 2.0 - 1.0) * jitterPercent / 100.0;
    return static_cast<qint64>(std::llround(static_cast<double>(offlinePassMs) * factor));
}

void BootstrapPlanner::forgetFailures()
{
    // A handshake on its way stays so: toxcore still holds its key. The ports go on in turn.
    for (Relay& relay : relays) {
        relay.failures = 0;
        relay.restsUntilMs = -1;
    }
}

BootstrapPlanner::Pass BootstrapPlanner::plan(const QList<DhtServer>& nodes,
                                              const std::vector<Link>& links,
                                              const Options& options, qint64 nowMs)
{
    Pass pass;
    pass.number = passes++;

    QSet<QString> linked;
    for (const Link& link : links) {
        if (const DhtServer* const node = nodeOf(nodes, link)) {
            linked.insert(node->publicKey.toString());
        }
    }
    // What the relays added before came to: a handshake toxcore has had its time for and that did
    // not end connected failed its pass.
    for (auto it = relays.begin(); it != relays.end(); ++it) {
        Relay& relay = it.value();
        if (linked.contains(it.key())) {
            relay.failures = 0;
            relay.addedAtMs = -1;
        } else if (relay.addedAtMs >= 0 && nowMs - relay.addedAtMs >= handshakeMs) {
            relay.addedAtMs = -1;
            if (++relay.failures >= failedPassesBeforeRest) {
                relay.failures = 0;
                relay.restsUntilMs = nowMs + restMs;
            }
        }
    }
    for (const Relay& relay : relays) {
        if (relay.addedAtMs >= 0) {
            ++pass.settling;
        }
    }

    std::vector<const DhtServer*> order = ordered(nodes);
    if (options.fastOnly) {
        std::vector<const DhtServer*> fast = fastSet(nodes);
        // A user's list of UDP nodes alone has none: its passes must not stop asking.
        if (!fast.empty()) {
            order.swap(fast);
        }
    }
    QHash<QString, int> perNetwork;
    for (const DhtServer* const node : order) {
        if (static_cast<int>(pass.relays.size()) >= relaysPerPass) {
            break;
        }
        if (!isRelay(*node)) {
            continue;
        }
        const QString key = node->publicKey.toString();
        if (linked.contains(key)) {
            continue;
        }
        Relay& relay = relays[key];
        if (relay.restsUntilMs > nowMs || relay.addedAtMs >= 0) {
            continue;
        }
        const QString network = networkOf(*node);
        if (perNetwork.value(network) >= relaysPerNetwork) {
            continue;
        }
        Target target;
        if (!relayTarget(*node, relay.attempts, options.ipv6, &target)) {
            continue;
        }
        ++perNetwork[network];
        ++relay.attempts;
        relay.addedAtMs = nowMs;
        pass.relays.push_back(target);
    }
    for (const Relay& relay : relays) {
        if (relay.restsUntilMs > nowMs) {
            ++pass.resting;
        }
    }

    // UDP: the ru and other nodes on both families, then a few hosting nodes by turns.
    std::vector<Target> hosting;
    for (const DhtServer* const node : order) {
        if (!node->statusUdp) {
            continue;
        }
        const QString v4 = ipv4Of(*node);
        const QString v6 = options.ipv6 ? ipv6Of(*node) : QString();
        if (node->tier == DhtServer::Tier::Hosting) {
            if (!v4.isEmpty() || !v6.isEmpty()) {
                const bool useIpv6 = v4.isEmpty();
                hosting.push_back(targetOf(*node, useIpv6 ? v6 : v4, node->udpPort, useIpv6));
            }
            continue;
        }
        if (!v4.isEmpty()) {
            pass.udp.push_back(targetOf(*node, v4, node->udpPort, false));
        }
        if (!v6.isEmpty()) {
            pass.udp.push_back(targetOf(*node, v6, node->udpPort, true));
        }
    }
    const int hostingCount = static_cast<int>(hosting.size());
    for (int i = 0; i < std::min(hostingUdpPerPass, hostingCount); ++i) {
        pass.udp.push_back(hosting[static_cast<size_t>((hostingUdpTurn + i) % hostingCount)]);
    }
    if (hostingCount > 0) {
        hostingUdpTurn = (hostingUdpTurn + hostingUdpPerPass) % hostingCount;
    }
    return pass;
}
