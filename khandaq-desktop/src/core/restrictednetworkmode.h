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

#include <QString>
#include <QStringList>

class QHostAddress;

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
 * - A change of network, Connect again, and the window coming to the front after the computer
 *   slept bring the passes back to full speed, for triggerMs at least; only another triggerMs
 *   without a way through slows them again. While the node is offline they also start the passes
 *   over, slow or not (liveness rule 13). A change of network also ends the episode: the new
 *   network gets its own triggerMs.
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
        /** The window came to the front after the computer slept (WakeWatch). */
        Foreground,
        /** Connect again, in Settings. */
        Manual,
    };

    /**
     * The state now, from the tox loop. network: the system reports one; reached: our node is
     * online, through a relay or the DHT. True when the mode came or went, for the window to show.
     */
    bool update(bool network, bool reached, qint64 nowMs);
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
 * KHANDAQ (28.11.2026, C5): whether the computer slept, as the wall clock between two turns of the
 * tox loop tells it, and whether the window is in front of the person since. Back at the window
 * after a sleep is what bringing the app to the front is on a phone: the restricted-network passes
 * go at full speed again then (RestrictedNetworkMode::Resume::Foreground).
 */
class WakeWatch
{
public:
    /** The loop turns every few milliseconds while the computer is awake: this gap is a sleep. */
    static constexpr qint64 sleepGapMs = 60 * 1000;

    /** A turn of the loop at wallMs. True when the computer slept and the window is in front. */
    bool turn(qint64 wallMs);
    /** The window came to the front, or left it. True when it came after a sleep. */
    bool setFront(bool front);

private:
    qint64 lastTurnMs = -1;
    bool inFront = false;
    bool slept = false;
};
