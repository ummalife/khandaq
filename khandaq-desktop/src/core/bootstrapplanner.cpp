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
constexpr qint64 BootstrapPlanner::judgedAfterMs;
constexpr int BootstrapPlanner::relaysEnough;
constexpr int BootstrapPlanner::relaysBesideConnected;
constexpr int BootstrapPlanner::restingRelaysTaken;
constexpr qint64 BootstrapPlanner::wakeStartOverMs;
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

/**
 * KHANDAQ (28.11.2026, rule 7): IPv4 is of use everywhere but on an IPv6-only network, and through
 * a proxy whatever the network.
 */
bool withIpv4(const BootstrapPlanner::Options& options)
{
    return options.proxied || !options.ipv6 || !options.ipv6Only;
}

/**
 * KHANDAQ (28.11.2026, rule 7): a node of the ru or other tier is asked on both its families, but
 * through a proxy, which takes IPv6 only where a node has no IPv4.
 */
bool bothFamilies(const DhtServer& node, const BootstrapPlanner::Options& options)
{
    return node.tier != DhtServer::Tier::Hosting && !options.proxied;
}

/** Whether toxcore can reach the node on an address of a family of use. */
bool reachable(const DhtServer& node, const BootstrapPlanner::Options& options)
{
    return (withIpv4(options) && !ipv4Of(node).isEmpty())
           || (options.ipv6 && !ipv6Of(node).isEmpty());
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
 * families, one after the other; a hosting node keeps to IPv4, or to IPv6 when it has no IPv4, and
 * so does every node through a proxy. On an IPv6-only network every node keeps to IPv6.
 */
bool relayTarget(const DhtServer& node, int attempt, const BootstrapPlanner::Options& options,
                 BootstrapPlanner::Target* target)
{
    if (node.tcpPorts.empty()) {
        return false;
    }
    const QString v4 = withIpv4(options) ? ipv4Of(node) : QString();
    const QString v6 = options.ipv6 ? ipv6Of(node) : QString();
    struct Address
    {
        QString host;
        bool ipv6;
    };
    std::vector<Address> addresses;
    if (!v4.isEmpty()) {
        addresses.push_back({v4, false});
    }
    if (!v6.isEmpty() && (addresses.empty() || bothFamilies(node, options))) {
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
            // KHANDAQ (28.11.2026, rule 9): of IPv4 or of IPv6 alone, as the list comes.
            inFastSet = static_cast<int>(fast->size()) < BootstrapPlanner::fastSetSize
                        && BootstrapPlanner::isRelay(*node)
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

void BootstrapPlanner::startOver(qint64 nowMs, bool newNetwork)
{
    for (Relay& relay : relays) {
        // One that had its time is judged no more: its failure would go with the others.
        if (relay.addedAtMs >= 0 && nowMs - relay.addedAtMs >= judgedAfterMs) {
            relay.addedAtMs = -1;
        }
        // A handshake on its way stays so, as toxcore still holds its key; one of the network
        // before leaves the budget to this one.
        if (newNetwork && relay.addedAtMs >= 0) {
            relay.stale = true;
        }
        relay.failures = 0;
        relay.restsUntilMs = -1;
    }
    passes = 0;
    startedOverAtMs = nowMs;
}

bool BootstrapPlanner::wake(qint64 nowMs)
{
    if (startedOverAtMs >= 0 && nowMs - startedOverAtMs < wakeStartOverMs) {
        return false;
    }
    startOver(nowMs, false);
    return true;
}

bool BootstrapPlanner::dropsStalledRelays(const Options& options)
{
    return !options.online;
}

void BootstrapPlanner::dropped(const std::vector<ToxPk>& keys, qint64 nowMs)
{
    for (const ToxPk& key : keys) {
        Relay& relay = relays[key.toString()];
        // Neither judged later nor taken at the next pass for one that dropped, which toxcore
        // connects again by itself (rule 12). Its turn of addresses goes on.
        relay.addedAtMs = -1;
        relay.linked = false;
        relay.failures = 0;
        relay.restsUntilMs = nowMs + restMs;
    }
}

BootstrapPlanner::Pass BootstrapPlanner::plan(const QList<DhtServer>& nodes,
                                              const std::vector<Link>& links,
                                              const Options& options, qint64 nowMs)
{
    Pass pass;
    pass.number = passes++;

    QSet<QString> linked;
    QSet<QString> linkedNetworks;
    for (const Link& link : links) {
        if (const DhtServer* const node = nodeOf(nodes, link)) {
            linked.insert(node->publicKey.toString());
            linkedNetworks.insert(networkOf(*node));
        }
    }
    // What the relays added before came to: a handshake toxcore has had its time for and that did
    // not end connected failed its pass.
    for (const QString& key : linked) {
        Relay& relay = relays[key];
        relay.linked = true;
        relay.failures = 0;
        relay.addedAtMs = -1;
        relay.restsUntilMs = -1;
        relay.stale = false;
        relay.fallback = false;
    }
    for (auto it = relays.begin(); it != relays.end(); ++it) {
        Relay& relay = it.value();
        if (linked.contains(it.key())) {
            continue;
        }
        if (relay.linked) {
            // KHANDAQ (28.11.2026, liveness rule 12): it dropped. toxcore connects it again to the
            // same address by itself, holding its key meanwhile and dropping an add of ours: it is
            // judged as one added now.
            relay.linked = false;
            relay.addedAtMs = nowMs;
        } else if (relay.addedAtMs >= 0 && nowMs - relay.addedAtMs >= judgedAfterMs) {
            relay.addedAtMs = -1;
            if (relay.stale) {
                // KHANDAQ (28.11.2026, liveness rule 13): begun on the network before, it says
                // nothing of this one.
            } else if (relay.fallback) {
                // KHANDAQ (28.11.2026, liveness rule 11): taken while it rested, it rests again,
                // whatever the connected count: the next pass takes the next ones.
                relay.failures = 0;
                relay.restsUntilMs = nowMs + restMs;
            } else if (!relay.spare && ++relay.failures >= failedPassesBeforeRest) {
                relay.failures = 0;
                relay.restsUntilMs = nowMs + restMs;
            }
        }
    }
    // KHANDAQ (28.11.2026, rule 3): the handshakes on their way count against the budget of the
    // pass and the cap of their network, so passes close together never have more than
    // relaysPerPass going; not those of a network that has gone since.
    QHash<QString, int> perNetwork;
    QSet<QString> counted;
    for (const DhtServer& node : nodes) {
        const QString key = node.publicKey.toString();
        const auto found = relays.constFind(key);
        if (found == relays.constEnd() || found->addedAtMs < 0 || found->stale
            || counted.contains(key)) {
            continue;
        }
        counted.insert(key);
        ++pass.settling;
        ++perNetwork[networkOf(node)];
    }

    std::vector<const DhtServer*> order = ordered(nodes);
    if (options.fastOnly) {
        std::vector<const DhtServer*> fast = fastSet(nodes);
        // A user's list of UDP nodes alone has none, and on an IPv6-only network a fast set of IPv4
        // alone reaches nothing: its passes must not stop asking.
        const auto ofUse = [&options](const DhtServer* node) { return reachable(*node, options); };
        if (std::any_of(fast.cbegin(), fast.cend(), ofUse)) {
            order.swap(fast);
        }
    }
    // KHANDAQ (28.11.2026, liveness rule 10): offline, connected relays do not stop new ones,
    // which come from networks none of them is in; beside relaysEnough of them, at most
    // relaysBesideConnected, which count no failure. Online, relaysEnough are all toxcore keeps.
    const bool enough = static_cast<int>(links.size()) >= relaysEnough;
    int budget = relaysPerPass - pass.settling;
    if (enough) {
        budget = options.online ? 0 : std::min(budget, relaysBesideConnected);
    }
    // A relay the pass may add, rests and handshakes aside.
    const auto candidate = [&](const DhtServer& node) {
        return isRelay(node) && !linked.contains(node.publicKey.toString())
               && (options.online || !linkedNetworks.contains(networkOf(node)));
    };
    // Adds the relay with its next address and port, within the cap of its network.
    const auto take = [&](const DhtServer& node, Relay& relay, bool fallback) {
        const QString network = networkOf(node);
        Target target;
        if (perNetwork.value(network) >= relaysPerNetwork
            || !relayTarget(node, relay.attempts, options, &target)) {
            return false;
        }
        ++perNetwork[network];
        ++relay.attempts;
        relay.addedAtMs = nowMs;
        relay.restsUntilMs = -1;
        relay.spare = enough;
        relay.stale = false;
        relay.fallback = fallback;
        pass.relays.push_back(target);
        return true;
    };
    // Those beside relaysEnough never rest: each such pass starts after the last one the pass
    // before took so, round the list, and one blocked pair cannot hold every pass.
    std::vector<const DhtServer*> turn = order;
    if (enough) {
        const auto last = std::find_if(turn.begin(), turn.end(), [this](const DhtServer* node) {
            return node->publicKey.toString() == spareTurn;
        });
        if (last != turn.end()) {
            std::rotate(turn.begin(), last + 1, turn.end());
        }
    }
    for (const DhtServer* const node : turn) {
        if (static_cast<int>(pass.relays.size()) >= budget) {
            break;
        }
        if (!candidate(*node)) {
            continue;
        }
        Relay& relay = relays[node->publicKey.toString()];
        if (relay.restsUntilMs > nowMs || relay.addedAtMs >= 0) {
            continue;
        }
        if (take(*node, relay, false) && enough) {
            spareTurn = node->publicKey.toString();
        }
    }
    // KHANDAQ (28.11.2026, liveness rule 11): offline, with nothing on its way, a pass that found
    // no relay to add takes the resting ones whose rest ends first. A TCP-only path, with UDP
    // blocked or through a proxy, has nothing else.
    if (!options.online && pass.settling == 0 && pass.relays.empty()) {
        using Resting = std::pair<qint64, const DhtServer*>;
        std::vector<Resting> resting;
        for (const DhtServer* const node : order) {
            const qint64 untilMs = relays.value(node->publicKey.toString()).restsUntilMs;
            if (candidate(*node) && untilMs > nowMs) {
                resting.emplace_back(untilMs, node);
            }
        }
        std::stable_sort(resting.begin(), resting.end(),
                         [](const Resting& a, const Resting& b) { return a.first < b.first; });
        for (const Resting& each : resting) {
            if (static_cast<int>(pass.relays.size()) >= restingRelaysTaken) {
                break;
            }
            take(*each.second, relays[each.second->publicKey.toString()], true);
        }
    }
    for (const Relay& relay : relays) {
        if (relay.restsUntilMs > nowMs) {
            ++pass.resting;
        }
    }

    // UDP: the ru and other nodes on both families, then a few hosting nodes by turns; on an
    // IPv6-only network, IPv6 alone; through a proxy, one family a node.
    std::vector<Target> hosting;
    for (const DhtServer* const node : order) {
        if (!node->statusUdp) {
            continue;
        }
        const QString v4 = withIpv4(options) ? ipv4Of(*node) : QString();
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
        if (!v6.isEmpty() && (v4.isEmpty() || bothFamilies(*node, options))) {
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
