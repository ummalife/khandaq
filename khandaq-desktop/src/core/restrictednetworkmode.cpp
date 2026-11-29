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

#include "restrictednetworkmode.h"

#include "src/core/bootstrapplanner.h"
#include "src/core/networkdiagnostics.h"

#include <QHostAddress>
#include <QNetworkInterface>
#include <QNetworkProxy>
#include <QUdpSocket>

#include <algorithm>
#include <map>
#include <utility>

constexpr qint64 RestrictedNetworkMode::triggerMs;
constexpr qint64 RestrictedNetworkMode::slowMinMs;
constexpr qint64 RestrictedNetworkMode::slowMaxMs;
constexpr qint64 WakeWatch::sleepGapMs;
constexpr qint64 WakeWatch::sameWakeMs;

namespace {
/** KHANDAQ (29.11.2026): the nodes of a tier a look asks the routes toward, one of each family. */
struct Toward
{
    QHostAddress ipv4;
    QHostAddress ipv6;
};
} // namespace

bool RestrictedNetworkMode::update(bool network, bool reached, qint64 nowMs, bool proxied)
{
    nodeOnline = reached;
    if (!network || reached || proxied) {
        failingSinceMs = -1;
    } else if (failingSinceMs < 0) {
        failingSinceMs = nowMs;
    }
    const bool next = failingSinceMs >= 0 && nowMs - failingSinceMs >= triggerMs;
    if (next == isRestricted) {
        return false;
    }
    isRestricted = next;
    if (next) {
        ++episodeCount;
        restrictedSinceMs = nowMs;
    } else {
        restrictedSinceMs = -1;
        fullSpeedUntilMs = -1;
    }
    return true;
}

bool RestrictedNetworkMode::resume(Resume why, qint64 nowMs)
{
    fullSpeedUntilMs = nowMs + triggerMs;
    if (why == Resume::NetworkChange && failingSinceMs >= 0) {
        // Another network: what the one before did says nothing of it.
        failingSinceMs = nowMs;
    }
    return !nodeOnline;
}

bool RestrictedNetworkMode::restricted() const
{
    return isRestricted;
}

bool RestrictedNetworkMode::slow(qint64 nowMs) const
{
    return slowAt(nowMs);
}

bool RestrictedNetworkMode::slowPassDue(qint64 nowMs) const
{
    return slowAt(nowMs) && nowMs >= nextSlowPassAtMs;
}

RestrictedNetworkMode::Pace RestrictedNetworkMode::pace(qint64 nowMs, double uniform)
{
    const bool slowNow = slowAt(nowMs);
    if (slowNow && nowMs < nextSlowPassAtMs) {
        return Pace::Wait;
    }
    const double within = std::min(1.0, std::max(0.0, uniform));
    const double spreadMs = static_cast<double>(slowMaxMs - slowMinMs) * within;
    nextSlowPassAtMs = nowMs + slowMinMs + static_cast<qint64>(spreadMs);
    return slowNow ? Pace::Slow : Pace::Full;
}

qint64 RestrictedNetworkMode::nextSlowPassInMs(qint64 nowMs) const
{
    return std::max<qint64>(0, nextSlowPassAtMs - nowMs);
}

int RestrictedNetworkMode::episodes() const
{
    return episodeCount;
}

QString RestrictedNetworkMode::summary(qint64 nowMs) const
{
    const QString episodesText = QStringLiteral("episodes=") + QString::number(episodeCount);
    if (!isRestricted) {
        return QStringLiteral("no ") + episodesText;
    }
    const QString paceText =
        slowAt(nowMs)
            ? QStringLiteral("pace=slow next_pass_in=")
                  + NetworkDiagnostics::duration(nextSlowPassInMs(nowMs))
            : QStringLiteral("pace=full for=")
                  + NetworkDiagnostics::duration(fullSpeedUntilMs - nowMs);
    return QStringLiteral("yes for=") + NetworkDiagnostics::duration(nowMs - restrictedSinceMs)
           + QLatin1Char(' ') + episodesText + QLatin1Char(' ') + paceText;
}

QStringList RestrictedNetworkMode::systemAddresses()
{
    QStringList addresses;
    // Link-local addresses come with every interface that is merely up, so they do not count.
    for (const QNetworkInterface& interface : QNetworkInterface::allInterfaces()) {
        const auto flags = interface.flags();
        if (!flags.testFlag(QNetworkInterface::IsUp)
            || !flags.testFlag(QNetworkInterface::IsRunning)
            || flags.testFlag(QNetworkInterface::IsLoopBack)) {
            continue;
        }
        for (const QNetworkAddressEntry& address : interface.addressEntries()) {
            if (address.ip().isGlobal()) {
                addresses.append(networkOf(address.ip()));
            }
        }
    }
    // A temporary IPv6 address and the stable one beside it are the same network.
    addresses.removeDuplicates();
    addresses.sort();
    return addresses;
}

QString RestrictedNetworkMode::networkOf(const QHostAddress& ip)
{
    if (ip.protocol() != QAbstractSocket::IPv6Protocol) {
        return ip.toString();
    }
    Q_IPV6ADDR network = ip.toIPv6Address();
    for (int i = 8; i < 16; ++i) {
        network[i] = 0;
    }
    return QHostAddress(network).toString() + QStringLiteral("/64");
}

bool RestrictedNetworkMode::systemReportsNetwork()
{
    return !systemAddresses().isEmpty();
}

bool RestrictedNetworkMode::slowAt(qint64 nowMs) const
{
    return isRestricted && nowMs >= fullSpeedUntilMs;
}

NetworkLook::NetworkLook()
    : NetworkLook(&NetworkLook::systemSourceToward)
{
}

NetworkLook::NetworkLook(SourceToward sourceToward_, OwnAddresses ownAddresses_)
    : sourceToward(std::move(sourceToward_))
    , ownAddresses(std::move(ownAddresses_))
{
}

bool NetworkLook::look(const QList<DhtServer>& nodes)
{
    // The tiers in their order, each with its first node of each family in the order of the
    // passes.
    std::map<DhtServer::Tier, Toward> tiers;
    for (const DhtServer* const node : BootstrapPlanner::ordered(nodes)) {
        Toward& toward = tiers[node->tier];
        const QHostAddress ipv4(node->ipv4);
        if (toward.ipv4.isNull() && ipv4.protocol() == QAbstractSocket::IPv4Protocol) {
            toward.ipv4 = ipv4;
        }
        const QHostAddress ipv6(node->ipv6);
        if (toward.ipv6.isNull() && ipv6.protocol() == QAbstractSocket::IPv6Protocol) {
            toward.ipv6 = ipv6;
        }
    }
    bool askedIpv4 = false;
    bool askedIpv6 = false;
    bool routedIpv4 = false;
    bool routedIpv6 = false;
    QStringList sources;
    for (const auto& tier : tiers) {
        const Toward& toward = tier.second;
        const QHostAddress fromIpv4 =
            toward.ipv4.isNull() ? QHostAddress() : sourceToward(toward.ipv4);
        const QHostAddress fromIpv6 =
            toward.ipv6.isNull() ? QHostAddress() : sourceToward(toward.ipv6);
        askedIpv4 = askedIpv4 || !toward.ipv4.isNull();
        askedIpv6 = askedIpv6 || !toward.ipv6.isNull();
        routedIpv4 = routedIpv4 || !fromIpv4.isNull();
        routedIpv6 = routedIpv6 || !fromIpv6.isNull();
        sources << RestrictedNetworkMode::networkOf(fromIpv4)
                << RestrictedNetworkMode::networkOf(fromIpv6);
    }
    reaches = routedIpv4 || routedIpv6;
    onlyIpv6 = askedIpv4 && !routedIpv4 && routedIpv6;
    QString network = sources.join(QLatin1Char(' '));
    if (!nodes.isEmpty() && !askedIpv4 && !askedIpv6) {
        // KHANDAQ (29.11.2026, review): a list of names alone asks no route: the mode would wait
        // for a network forever, the same one at every look. An empty list knows none, as before.
        const QStringList own = ownAddresses();
        reaches = !own.isEmpty();
        network = own.join(QLatin1Char(' '));
    }
    const bool another = looked && network != seen;
    looked = true;
    seen = network;
    return another;
}

bool NetworkLook::network() const
{
    return reaches;
}

bool NetworkLook::ipv6Only() const
{
    return onlyIpv6;
}

QHostAddress NetworkLook::systemSourceToward(const QHostAddress& host)
{
    QUdpSocket probe;
    probe.setProxy(QNetworkProxy::NoProxy);
    // Any port: nothing is sent.
    probe.connectToHost(host, 9);
    if (probe.state() != QAbstractSocket::ConnectedState) {
        return QHostAddress();
    }
    const QHostAddress source = probe.localAddress();
    return source.isGlobal() ? source : QHostAddress();
}

bool WakeWatch::turn(qint64 wallMs)
{
    // A clock set back is no sleep.
    const bool slept = lastTurnMs >= 0 && wallMs - lastTurnMs >= sleepGapMs;
    lastTurnMs = wallMs;
    return slept;
}

bool WakeWatch::woke(qint64 wallMs)
{
    // Either way: a clock set back a little after the wake is no other wake either.
    if (wakeMs >= 0 && qAbs(wallMs - wakeMs) < sameWakeMs) {
        return false;
    }
    wakeMs = wallMs;
    return true;
}
