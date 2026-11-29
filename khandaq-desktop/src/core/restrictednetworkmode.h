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

#include <QHostAddress>
#include <QList>
#include <QString>
#include <QStringList>

#include <functional>

/**
 * KHANDAQ (28.11.2026, C5): restricted-network mode, for mobile internet under a whitelist or shut
 * down, by the rules the phones follow too (RestrictedNetworkMode on Android).
 *
 * - It comes when the system reports a network, yet for triggerMs our node stayed offline. Where
 *   the desktop shows the state of the node, the line under the name and Settings, Network, it
 *   then says that Khandaq gets no connection through this internet
 *   (Air::NetworkState::Restricted): one hint for the episode. The episode lasts until the node
 *   connects, the network goes, or another network comes. A relay that connects ends nothing
 *   (liveness rule 14): one can finish its handshake and then freeze.
 * - The passes slow down: one every 2 to 5 minutes, drawn afresh each time, with the fast set
 *   only. They never stop, so a network that opens again is found within a pass.
 * - A change of network, Connect again, and a wake of the computer, which the desktop takes as a
 *   change of network (C11), bring the passes back to full speed, for triggerMs at least; only
 *   another triggerMs without a way through slows them again. While the node is offline they also
 *   start the passes over, slow or not (liveness rule 13); a wake does, online or not (rule 21). A
 *   change of network also ends the episode: the new network gets its own triggerMs.
 * - Through a proxy the mode stays off (liveness rule 14): a dead proxy is not a restricted
 *   network, and the hint would send the person looking for the wrong cause.
 *
 * A real outage looks the same from here, so the hint says "usually". Times are of a monotonic
 * clock, in milliseconds. It knows nothing of toxcore: the core feeds it and asks it.
 */
class RestrictedNetworkMode
{
public:
    /** A network with no way through for this long is restricted. */
    static constexpr qint64 triggerMs = 3 * 60 * 1000;
    /** Restricted, a pass comes this long after the one before at the soonest... */
    static constexpr qint64 slowMinMs = 2 * 60 * 1000;
    /** ...and at the latest. */
    static constexpr qint64 slowMaxMs = 5 * 60 * 1000;

    /** How a pass that is asked for goes. */
    enum class Pace
    {
        /** As asked: not restricted, or brought back to full speed. */
        Full,
        /** Restricted, and a pass is due: the fast set only. */
        Slow,
        /** Restricted, and the next pass is not due yet: none now. */
        Wait,
    };

    /** What brings the passes back to full speed. */
    enum class Resume
    {
        NetworkChange,
        /**
         * The app came to the front, as on the phones. KHANDAQ (29.11.2026, C11): the desktop takes
         * a wake of the computer as a change of network instead.
         */
        Foreground,
        /** Connect again, in Settings. */
        Manual,
    };

    /**
     * The state now, from the tox loop. network: the system reports one; reached: our node is
     * online, through a relay or the DHT; proxied: toxcore goes through a proxy, and the mode
     * stays off. True when the mode came or went, for the window to show.
     */
    bool update(bool network, bool reached, qint64 nowMs, bool proxied = false);
    /**
     * Full speed again, for triggerMs at least. True while our node is offline (the last update),
     * slow passes or not: the caller then starts the passes over (BootstrapPlanner::startOver,
     * liveness rule 13).
     */
    bool resume(Resume why, qint64 nowMs);
    /** The episode is on: the window says so. */
    bool restricted() const;
    /** Restricted and not brought back to full speed: the passes keep the slow pace. */
    bool slow(qint64 nowMs) const;
    /** The slow pace has a pass due now: the tox loop asks for one then. */
    bool slowPassDue(qint64 nowMs) const;
    /**
     * For a pass about to run: how it goes. Every pass that runs, of either kind, sets when the
     * next slow one is due; uniform, from 0 to 1, places it between slowMinMs and slowMaxMs.
     */
    Pace pace(qint64 nowMs, double uniform);
    /** How long until the next slow pass is due; 0 when it is due now. */
    qint64 nextSlowPassInMs(qint64 nowMs) const;
    /** How many episodes there were since the node started. */
    int episodes() const;
    /**
     * For "Copy diagnostics", as the phones say it: "no episodes=1", or "yes for=3m10s
     * episodes=1 pace=slow next_pass_in=2m05s", or "... pace=full for=2m59s".
     */
    QString summary(qint64 nowMs) const;

    /**
     * The global addresses of the interfaces that are up and running, but the loopback, each as
     * networkOf says it, sorted: whether the system reports a network, and which one it is. It
     * looks at every interface, so call it every few seconds at most. The addresses are for
     * comparing, never for a log.
     */
    static QStringList systemAddresses();
    /**
     * An address as far as it names the network: an IPv4 one whole, an IPv6 one by its first 64
     * bits ("2001:db8:1:2::/64"), since temporary IPv6 addresses (RFC 4941) come and go by
     * themselves every day on the same network. Two routers often hand out the same IPv4 subnet,
     * so there the whole address tells them apart.
     */
    static QString networkOf(const QHostAddress& ip);
    /** Whether the system reports a network: it has a global address (systemAddresses). */
    static bool systemReportsNetwork();

private:
    bool slowAt(qint64 nowMs) const;

    /** Since when the system has had a network and our node no way through; -1 otherwise. */
    qint64 failingSinceMs = -1;
    /** The passes go at full speed until then, whatever the mode. */
    qint64 fullSpeedUntilMs = -1;
    /** The soonest the next slow pass runs: 2 to 5 minutes after the last pass of any kind. */
    qint64 nextSlowPassAtMs = -1;
    bool isRestricted = false;
    qint64 restrictedSinceMs = -1;
    int episodeCount = 0;
    /** Our node was online at the last update. */
    bool nodeOnline = false;
};

/**
 * KHANDAQ (28.11.2026, C5 and rules 7 and 13, review of desktop wave 1): which network the system
 * is on, as its routes toward the node list tell it. For each family the system is asked which of
 * its addresses it would send from toward a node of the list: the IPv4 one whole and the IPv6 one
 * by its first 64 bits (RestrictedNetworkMode::networkOf) name the network.
 *
 * - An interface that carries none of that, of a virtual machine, a container, or a VPN of other
 *   routes, changes nothing.
 * - KHANDAQ (29.11.2026): a node of every tier is asked toward. A VPN that leaves the addresses of
 *   Russia out of its tunnel, as split tunnels there do, routes the ru tier one way and the others
 *   another: coming up or going down, it changes the routes toward some tiers alone.
 * - Two hotspots that hand out the same IPv4 address differ by their IPv6 prefix, or by the system
 *   going offline between them, which the core takes as another network too.
 * - A node's own address is asked, never a reserved block that a system may route nowhere.
 *
 * The addresses are for comparing, never for a log.
 */
class NetworkLook
{
public:
    /** The address the system would send from toward a host; null where no route goes. */
    using SourceToward = std::function<QHostAddress(const QHostAddress& host)>;
    /**
     * KHANDAQ (29.11.2026, review): the system's own addresses, as
     * RestrictedNetworkMode::systemAddresses gives them.
     */
    using OwnAddresses = std::function<QStringList()>;

    NetworkLook();
    explicit NetworkLook(SourceToward sourceToward,
                         OwnAddresses ownAddresses = &RestrictedNetworkMode::systemAddresses);

    /**
     * Looks again, toward the first node of every tier in the order of the passes with an IP
     * literal of each family, at most six nodes: the sources of all those routes name the
     * network. Only the literals of the nodes are asked toward, never a name. KHANDAQ
     * (29.11.2026, review): a list of names alone asks no route, so the system's own addresses
     * name the network then, and tell whether there is one. True when the network is another one
     * than at the look before, none included; never at the first look.
     */
    bool look(const QList<DhtServer>& nodes);
    /** A route goes toward the list: the system has a network. */
    bool network() const;
    /**
     * KHANDAQ (rule 7): a route goes toward the list on IPv6, and toward none of the IPv4 nodes
     * asked, of any tier, as on an IPv6-only network with NAT64.
     */
    bool ipv6Only() const;

    /**
     * The address a route of the system picks toward the host, from a UDP socket that connects,
     * which sends nothing. Null without a route, and for a loopback or link-local address, which a
     * BSD system takes where no route goes.
     */
    static QHostAddress systemSourceToward(const QHostAddress& host);

private:
    SourceToward sourceToward;
    OwnAddresses ownAddresses;
    bool looked = false;
    /** The network at the last look, as networkOf names its sources. */
    QString seen;
    bool reaches = false;
    bool onlyIpv6 = false;
};

/**
 * KHANDAQ (28.11.2026, C5): whether the computer slept, as the wall clock between two turns of the
 * tox loop tells it. KHANDAQ (29.11.2026, C11, docs/NETWORK.md rules 22 and 23): the window in
 * front or not, and which signs of a wake, a gap of the loop or the system's word (SleepWatch), are
 * one wake. The wall clock throughout: the monotonic clocks of Linux and macOS do not count a
 * sleep, so two wakes a sleep apart would be one by them.
 */
class WakeWatch
{
public:
    /** The loop turns every few milliseconds while the computer is awake: this gap is a sleep. */
    static constexpr qint64 sleepGapMs = 60 * 1000;
    /** The signs within this long of the first sign of a wake are that wake. */
    static constexpr qint64 sameWakeMs = 60 * 1000;

    /** A turn of the loop at wallMs. True when the computer slept since the turn before. */
    bool turn(qint64 wallMs);
    /**
     * A sign of a wake at wallMs, of the loop (turn) or of the system. True for a new wake; false
     * within sameWakeMs of the first sign of the one before, a clock set back a little included.
     */
    bool woke(qint64 wallMs);

private:
    qint64 lastTurnMs = -1;
    /** The first sign of the last wake; -1 before. */
    qint64 wakeMs = -1;
};
