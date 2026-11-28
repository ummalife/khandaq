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

#pragma once

#include "src/core/dhtserver.h"
#include "src/core/networkdiagnostics.h"

#include <QHash>
#include <QList>
#include <QString>

#include <vector>

/**
 * KHANDAQ (28.11.2026): which bootstrap nodes a pass asks, and how, by the rules every client
 * follows (docs/NETWORK.md, "Bootstrap list, tiers and the fast set"). It knows nothing of toxcore:
 * the core gives it the node list, the relays toxcore holds a connection to and a monotonic clock,
 * and hands toxcore what the pass says.
 *
 * - Relays come by tier (ru, other, hosting), the fast set first, list order otherwise. A node
 *   without a TCP port is never a relay.
 * - A relay that is not connected is added with its next address. On its n-th attempt a node of one
 *   address takes tcp_ports[n % len]; a node of the ru or other tier with an IPv4 and an IPv6
 *   address changes family from one attempt to the next, and moves to its next port once both
 *   families had the port. toxcore keeps one connection per relay key, the first address added
 *   winning: a pass adds a key once, and not again while its handshake may still be on its way.
 * - On a network with IPv6 and no route to IPv4 (Options::ipv6Only) every node, hosting too, is
 *   asked on its IPv6 address alone, and one without is left out.
 * - At most 6 new relays a pass, at most 2 of one network (ASN); a node without an ASN, such as one
 *   of a user's list, is a network of its own.
 * - A relay that failed 2 passes in a row rests for 5 minutes.
 * - Liveness (28.11.2026): while relays are connected a pass still adds up to 2, from networks none
 *   of them is in; a pass never ends without a TCP candidate while none is connected; a relay is
 *   judged 15 s after its add; and the passes can start over.
 * - UDP bootstrap goes to every ru and other node, to both its addresses, and then to at most 2
 *   hosting nodes, which take turns from pass to pass.
 * - Only IP literals reach toxcore, so it never asks DNS on its thread: an address that is a name
 *   is left out. The core resolves the names of a user's list elsewhere first.
 */
class BootstrapPlanner
{
public:
    static constexpr int relaysPerPass = 6;
    static constexpr int relaysPerNetwork = 2;
    static constexpr int hostingUdpPerPass = 2;
    static constexpr int failedPassesBeforeRest = 2;
    static constexpr qint64 restMs = 5 * 60 * 1000;
    /**
     * KHANDAQ (28.11.2026, liveness rule 12): a relay added is judged this long after, not sooner.
     * toxcore gives one that never connected 10 s (TCP_CONNECTION_TIMEOUT, in whole seconds and
     * checked on a later turn), and drops an add for a key it still holds.
     */
    static constexpr qint64 judgedAfterMs = 15 * 1000;
    /**
     * KHANDAQ (28.11.2026, liveness rule 10): while relays are connected a pass adds at most this
     * many more, from networks none of them is in. A relay can finish its handshake and then
     * freeze, and toxcore connects it again to the same address: connected proves nothing.
     */
    static constexpr int relaysBesideConnected = 2;
    /**
     * KHANDAQ (28.11.2026, liveness rule 11): with no relay connected, none on its way and none to
     * add, a pass takes this many of the resting ones, those whose rest ends first.
     */
    static constexpr int restingRelaysTaken = 2;
    static constexpr int fastSetSize = 8;
    /** While the node is offline, a pass comes this often, give or take jitterPercent. */
    static constexpr qint64 offlinePassMs = 15 * 1000;
    static constexpr int jitterPercent = 30;

    /** An address toxcore is given, and the node it belongs to. */
    struct Target
    {
        /** An IP literal. */
        QString host;
        quint16 port = 0;
        ToxPk publicKey;
        DhtServer::Tier tier = DhtServer::Tier::Other;
        quint32 asn = 0;
        bool ipv6 = false;
    };

    /** What one pass asks, in the order toxcore gets it. */
    struct Pass
    {
        /** Counted from 0. */
        int number = 0;
        std::vector<Target> udp;
        std::vector<Target> relays;
        /** How many relays rest after failed passes. */
        int resting = 0;
        /** KHANDAQ (28.11.2026, C10): how many added before might still be on their way. */
        int settling = 0;
    };

    /** A relay toxcore holds a connection to, as tox_get_all_tcp_relays reports it. */
    using Link = NetworkDiagnostics::Relay;

    struct Options
    {
        /** toxcore runs with IPv6, so IPv6 addresses are of use. */
        bool ipv6 = true;
        /**
         * KHANDAQ (28.11.2026, C5): a slow pass of the restricted-network mode, which asks the
         * fast set only, by the same rules. A list without a fast set gives every node its turn.
         */
        bool fastOnly = false;
        /**
         * KHANDAQ (28.11.2026, rule 7): the system has IPv6 and no route to IPv4, as an IPv6-only
         * network with NAT64. toxcore makes no NAT64 address of an IPv4 literal: every node is
         * asked on IPv6, and one without is left out. Of no effect while ipv6 is false.
         */
        bool ipv6Only = false;
    };

    /** The next pass, at nowMs of a monotonic clock. */
    Pass plan(const QList<DhtServer>& nodes, const std::vector<Link>& links, const Options& options,
              qint64 nowMs);
    /**
     * KHANDAQ (28.11.2026, liveness rule 13): starts over, as on a new network: no relay rests or
     * has failed, each takes its first address and port again, and the passes count from 0.
     */
    void startOver();

    /** Whether a node can be a TCP relay: the list says TCP works and names a port. */
    static bool isRelay(const DhtServer& node);
    /**
     * The nodes in the order passes try them: by tier, the fast set first, list order otherwise. A
     * list that marks no node as fast, an older or a user's file, falls back to its first 8 relays,
     * at most 2 of one network (rule 9, of IPv6 alone too since 28.11.2026).
     */
    static std::vector<const DhtServer*> ordered(const QList<DhtServer>& nodes);
    /** KHANDAQ (28.11.2026, C10): the fast set of the nodes, the head of ordered. */
    static std::vector<const DhtServer*> fastSet(const QList<DhtServer>& nodes);
    /** The node of the list a connected relay is, or nullptr for one the list does not have. */
    static const DhtServer* nodeOf(const QList<DhtServer>& nodes, const Link& link);
    /** The wait until the next pass: offlinePassMs, give or take 30 %; uniform is in [0, 1). */
    static qint64 nextPassMs(double uniform);

private:
    struct Relay
    {
        /** How many passes added it. */
        int attempts = 0;
        /** The passes in a row it failed. */
        int failures = 0;
        /** When a pass added it, while its handshake may still be on its way; -1 otherwise. */
        qint64 addedAtMs = -1;
        /** Until when it rests; -1 when it does not. */
        qint64 restsUntilMs = -1;
        /** KHANDAQ (28.11.2026, liveness rule 12): connected at the last pass. */
        bool linked = false;
    };

    /** By the relay's key. */
    QHash<QString, Relay> relays;
    int passes = 0;
    int hostingUdpTurn = 0;
};
