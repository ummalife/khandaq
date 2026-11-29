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

#include "src/core/restrictednetworkmode.h"

#include <QHash>
#include <QHostAddress>
#include <QtTest/QtTest>

using Mode = RestrictedNetworkMode;
using Pace = RestrictedNetworkMode::Pace;
using Resume = RestrictedNetworkMode::Resume;

namespace {
constexpr qint64 second = 1000;
constexpr qint64 minute = 60 * second;

/** A mode on a network that let nothing through from 0 until nowMs, with a pass at 0. */
Mode restrictedAt(qint64 nowMs)
{
    Mode mode;
    mode.update(true, false, 0);
    mode.pace(0, 0.0);
    mode.update(true, false, nowMs);
    return mode;
}

DhtServer listed(int key, DhtServer::Tier tier, const QString& ipv4, const QString& ipv6)
{
    DhtServer made;
    made.statusUdp = true;
    made.statusTcp = true;
    made.ipv4 = ipv4;
    made.ipv6 = ipv6;
    made.publicKey = ToxPk(QString::number(key, 16).rightJustified(64, QLatin1Char('0')));
    made.udpPort = 33445;
    made.tcpPorts = {443};
    made.tier = tier;
    made.asn = 64500 + static_cast<quint32>(key);
    return made;
}

/**
 * The routes of a system as a test sets them: the source of each host, and what was asked; and
 * its own addresses.
 */
struct Routes
{
    QHash<QString, QString> sources;
    QStringList asked;
    QStringList own;

    NetworkLook look()
    {
        return NetworkLook(
            [this](const QHostAddress& host) {
                asked << host.toString();
                return QHostAddress(sources.value(host.toString()));
            },
            [this]() { return own; });
    }
};
} // namespace

/**
 * KHANDAQ (28.11.2026, C5): restricted-network mode as the phones have it: when it comes and
 * goes, the slow pace of the passes, what brings them back to full speed, and the sleeps of the
 * computer that coming back to the window ends.
 */
class TestRestrictedNetworkMode : public QObject
{
    Q_OBJECT

private slots:
    void threeMinutesWithANetworkAndNoWayThroughIsRestricted();
    void noNetworkOrAWayThroughIsNoEpisode();
    void onlyTheNodeConnectingStartsTheThreeMinutesAgain();
    void theEpisodeEndsWhenTheNodeConnects();
    void passesComeEveryTwoToFiveMinutesWithTheFastSetOnly();
    void thePassesNeverStop();
    void comingBackGoesAtFullSpeedForThreeMinutes();
    void comingBackStartsOverWheneverTheNodeIsOffline();
    void anotherNetworkEndsTheEpisode();
    void aNewTemporaryAddressIsNoNewNetwork();
    void aProxyKeepsTheModeOff();
    void theNetworkIsKnownByTheRoutesTowardTheList();
    void aSplitTunnelIsAnotherNetwork();
    void anIpv4RouteTowardAnyTierIsNoIpv6OnlyNetwork();
    void aListWithoutAFamilyAsksNothingOfIt();
    void aListOfNamesAloneGoesByTheSystemsOwnAddresses();
    void theSystemSourceOfALoopbackRouteIsNone();
    void theSummarySaysTheModeAndThePace();
    void aGapIsASleepWithTheWindowInFrontOrNot();
    void aShortGapOrAClockSetBackIsNoSleep();
    void aSignOfTheSystemAndAGapWithinAMinuteAreOneWake();
};

void TestRestrictedNetworkMode::threeMinutesWithANetworkAndNoWayThroughIsRestricted()
{
    Mode mode;
    QVERIFY(!mode.update(true, false, 0));
    QVERIFY(!mode.update(true, false, Mode::triggerMs - 1));
    QVERIFY(!mode.restricted());
    // The mode comes: the caller is told, once.
    QVERIFY(mode.update(true, false, Mode::triggerMs));
    QVERIFY(mode.restricted());
    QCOMPARE(mode.episodes(), 1);
    QVERIFY(!mode.update(true, false, Mode::triggerMs + minute));
    QVERIFY(mode.restricted());
    QVERIFY(mode.slow(Mode::triggerMs + minute));
}

void TestRestrictedNetworkMode::noNetworkOrAWayThroughIsNoEpisode()
{
    // Without a network the node is offline, which the window says as it is.
    Mode offline;
    for (qint64 now = 0; now <= 2 * Mode::triggerMs; now += 5 * second) {
        QVERIFY(!offline.update(false, false, now));
    }
    QVERIFY(!offline.restricted());

    // A network that comes and goes starts its three minutes when it comes.
    Mode flaky;
    flaky.update(true, false, 0);
    flaky.update(false, false, 2 * minute);
    flaky.update(true, false, 2 * minute + second);
    QVERIFY(!flaky.update(true, false, Mode::triggerMs + 2 * minute));
    QVERIFY(flaky.update(true, false, Mode::triggerMs + 2 * minute + second));

    // Online at times: never three minutes without a way through.
    Mode online;
    for (qint64 now = 0; now <= 3 * Mode::triggerMs; now += minute) {
        QVERIFY(!online.update(true, false, now));
        QVERIFY(!online.update(true, true, now + 30 * second));
    }
    QCOMPARE(online.episodes(), 0);
}

void TestRestrictedNetworkMode::onlyTheNodeConnectingStartsTheThreeMinutesAgain()
{
    // KHANDAQ (28.11.2026, liveness rule 14): a relay can finish its handshake and then freeze, so
    // the mode is told of the node alone. The node online a moment starts the three minutes again.
    Mode mode;
    mode.update(true, false, 0);
    QVERIFY(!mode.update(true, true, 2 * minute));
    QVERIFY(!mode.update(true, false, 2 * minute + second));
    QVERIFY(!mode.update(true, false, Mode::triggerMs));
    QVERIFY(!mode.update(true, false, 2 * minute + second + Mode::triggerMs - 1));
    QVERIFY(mode.update(true, false, 2 * minute + second + Mode::triggerMs));
    QVERIFY(mode.restricted());
}

void TestRestrictedNetworkMode::theEpisodeEndsWhenTheNodeConnects()
{
    Mode mode = restrictedAt(Mode::triggerMs);
    QVERIFY(mode.restricted());
    QVERIFY(mode.update(true, true, Mode::triggerMs + minute));
    QVERIFY(!mode.restricted());
    QVERIFY(!mode.slow(Mode::triggerMs + minute));
    // The next episode is another one, after three more minutes without a way through.
    const qint64 lost = Mode::triggerMs + 2 * minute;
    QVERIFY(!mode.update(true, false, lost));
    QVERIFY(mode.update(true, false, lost + Mode::triggerMs));
    QCOMPARE(mode.episodes(), 2);
    // The network gone ends it too: the node is offline, as the window says.
    QVERIFY(mode.update(false, false, lost + Mode::triggerMs + second));
    QVERIFY(!mode.restricted());
}

void TestRestrictedNetworkMode::passesComeEveryTwoToFiveMinutesWithTheFastSetOnly()
{
    Mode mode;
    mode.update(true, false, 0);
    // Not restricted yet: every pass goes at once, as asked, and says when a slow one would come.
    QCOMPARE(mode.pace(0, 0.0), Pace::Full);
    QCOMPARE(mode.pace(15 * second, 1.0), Pace::Full);
    const qint64 now = Mode::triggerMs;
    mode.update(true, false, now);
    QVERIFY(mode.restricted());
    // The last pass, at 15 s with the latest draw, puts the next one 5 minutes after it.
    const qint64 due = 15 * second + Mode::slowMaxMs;
    QVERIFY(!mode.slowPassDue(due - 1));
    QCOMPARE(mode.pace(due - 1, 0.5), Pace::Wait);
    QVERIFY(mode.slowPassDue(due));
    QCOMPARE(mode.pace(due, 0.0), Pace::Slow);
    // The earliest draw: 2 minutes after the pass.
    QVERIFY(!mode.slowPassDue(due + Mode::slowMinMs - 1));
    QVERIFY(mode.slowPassDue(due + Mode::slowMinMs));
    QCOMPARE(mode.pace(due + Mode::slowMinMs, 0.5), Pace::Slow);
    // Halfway: 3.5 minutes after it.
    const qint64 halfway = due + Mode::slowMinMs + (Mode::slowMinMs + Mode::slowMaxMs) / 2;
    QVERIFY(!mode.slowPassDue(halfway - 1));
    QVERIFY(mode.slowPassDue(halfway));
    // A draw outside 0 to 1 stays within the pace.
    QCOMPARE(mode.pace(halfway, 7.0), Pace::Slow);
    QVERIFY(!mode.slowPassDue(halfway + Mode::slowMaxMs - 1));
    QVERIFY(mode.slowPassDue(halfway + Mode::slowMaxMs));
}

void TestRestrictedNetworkMode::thePassesNeverStop()
{
    // A whole day restricted: a pass every 2 to 5 minutes, and never a longer gap.
    Mode mode = restrictedAt(Mode::triggerMs);
    qint64 last = 0;
    int passes = 0;
    for (qint64 now = Mode::triggerMs; now <= 24 * 60 * minute; now += second) {
        mode.update(true, false, now);
        if (mode.slowPassDue(now)) {
            QCOMPARE(mode.pace(now, (passes % 7) / 6.0), Pace::Slow);
            QVERIFY(now - last >= Mode::slowMinMs);
            QVERIFY(now - last <= Mode::slowMaxMs);
            last = now;
            ++passes;
        }
    }
    QVERIFY2(passes >= 24 * 60 / 5, qPrintable(QString::number(passes)));
    QVERIFY(mode.restricted());
}

void TestRestrictedNetworkMode::comingBackGoesAtFullSpeedForThreeMinutes()
{
    for (const Resume why : {Resume::Foreground, Resume::Manual}) {
        const qint64 now = Mode::triggerMs + minute;
        Mode mode = restrictedAt(now);
        QVERIFY(mode.slow(now));
        // The passes were slow: the caller asks for one now, with every relay.
        QVERIFY(mode.resume(why, now));
        QVERIFY(!mode.slow(now));
        QCOMPARE(mode.pace(now, 0.5), Pace::Full);
        // At full speed, a pass goes as asked.
        QCOMPARE(mode.pace(now + 15 * second, 0.5), Pace::Full);
        // Coming back again meanwhile, still offline, starts the passes over again (liveness rule
        // 13), slow or not.
        QVERIFY(mode.resume(why, now + 30 * second));
        // The episode stays: the network still lets nothing through.
        QVERIFY(mode.restricted());
        QVERIFY(!mode.update(true, false, now + minute));
        // Three minutes after the last coming back, the passes slow down again.
        const qint64 slowAgain = now + 30 * second + Mode::triggerMs;
        QVERIFY(!mode.slow(slowAgain - 1));
        QVERIFY(mode.slow(slowAgain));
    }

    // Online, coming back asks for nothing.
    Mode calm;
    calm.update(true, true, 0);
    QVERIFY(!calm.resume(Resume::Foreground, minute));
    QVERIFY(!calm.resume(Resume::NetworkChange, minute));
}

void TestRestrictedNetworkMode::comingBackStartsOverWheneverTheNodeIsOffline()
{
    // KHANDAQ (28.11.2026, liveness rule 13): a minute offline, far from restricted and at full
    // speed: another network, the app in front as on the phones and Connect again start the passes
    // over.
    for (const Resume why : {Resume::NetworkChange, Resume::Foreground, Resume::Manual}) {
        Mode mode;
        mode.update(true, false, 0);
        QVERIFY(!mode.update(true, false, minute));
        QVERIFY(!mode.slow(minute));
        QVERIFY(mode.resume(why, minute));
        // Without a network too: it may be back by the time the pass goes.
        Mode none;
        none.update(false, false, 0);
        QVERIFY(none.resume(why, minute));
        // Online, nothing starts over.
        mode.update(true, true, 2 * minute);
        QVERIFY(!mode.resume(why, 2 * minute));
    }
}

void TestRestrictedNetworkMode::anotherNetworkEndsTheEpisode()
{
    const qint64 now = Mode::triggerMs + minute;
    Mode mode = restrictedAt(now);
    QVERIFY(mode.resume(Resume::NetworkChange, now));
    // The next look ends the episode, and the new network gets its own three minutes.
    QVERIFY(mode.update(true, false, now + second));
    QVERIFY(!mode.restricted());
    QVERIFY(!mode.update(true, false, now + Mode::triggerMs - 1));
    QVERIFY(mode.update(true, false, now + Mode::triggerMs));
    QCOMPARE(mode.episodes(), 2);
}

void TestRestrictedNetworkMode::aNewTemporaryAddressIsNoNewNetwork()
{
    // The stable IPv6 address and a temporary one (RFC 4941) beside it on the same network.
    const QString stable =
        Mode::networkOf(QHostAddress(QStringLiteral("2001:db8:1:2:a1b2:c3d4:e5f6:789")));
    QCOMPARE(stable, QStringLiteral("2001:db8:1:2::/64"));
    QCOMPARE(Mode::networkOf(QHostAddress(QStringLiteral("2001:db8:1:2:5e1:9a7:3c2d:4b8"))),
             stable);
    QCOMPARE(Mode::networkOf(QHostAddress(QStringLiteral("2001:db8:1:3::5"))),
             QStringLiteral("2001:db8:1:3::/64"));
    // Two routers on 192.168.1.0/24 are two networks: an IPv4 address counts whole.
    QCOMPARE(Mode::networkOf(QHostAddress(QStringLiteral("192.168.1.23"))),
             QStringLiteral("192.168.1.23"));
    QCOMPARE(Mode::networkOf(QHostAddress(QStringLiteral("10.12.0.7"))),
             QStringLiteral("10.12.0.7"));
}

void TestRestrictedNetworkMode::aProxyKeepsTheModeOff()
{
    // KHANDAQ (28.11.2026, liveness rule 14): a dead proxy is not a restricted network, and the
    // hint would send the person looking for the wrong cause.
    Mode proxied;
    QVERIFY(!proxied.update(true, false, 0, true));
    proxied.pace(0, 0.0);
    QVERIFY(!proxied.update(true, false, Mode::triggerMs, true));
    QVERIFY(!proxied.update(true, false, 10 * Mode::triggerMs, true));
    QVERIFY(!proxied.restricted());
    QVERIFY(!proxied.slow(10 * Mode::triggerMs));
    QCOMPARE(proxied.pace(10 * Mode::triggerMs, 0.0), Pace::Full);
    QCOMPARE(proxied.episodes(), 0);
}

void TestRestrictedNetworkMode::theNetworkIsKnownByTheRoutesTowardTheList()
{
    // KHANDAQ (28.11.2026, review of desktop wave 1): the source address a route picks toward a
    // node of the list, for each family, names the network. A name is not asked toward, and no
    // reserved block, which a system may route nowhere: only the nodes' own addresses.
    const QList<DhtServer> nodes{
        listed(1, DhtServer::Tier::Ru, QStringLiteral("tox.example.org"), QString()),
        listed(2, DhtServer::Tier::Ru, QStringLiteral("198.51.100.2"), QString()),
        listed(3, DhtServer::Tier::Other, QStringLiteral("198.51.100.3"),
               QStringLiteral("2001:db8::3"))};
    Routes routes;
    routes.sources.insert(QStringLiteral("198.51.100.2"), QStringLiteral("192.168.1.20"));
    routes.sources.insert(QStringLiteral("2001:db8::3"),
                          QStringLiteral("2001:db8:aaaa:1:1111:2222:3333:4444"));
    NetworkLook look = routes.look();
    QVERIFY(!look.look(nodes));
    QVERIFY(look.network());
    QVERIFY(!look.ipv6Only());
    // KHANDAQ (29.11.2026): of every tier, in their order.
    QCOMPARE(routes.asked,
             (QStringList{QStringLiteral("198.51.100.2"), QStringLiteral("198.51.100.3"),
                          QStringLiteral("2001:db8::3")}));

    // The routes alone count: an interface that carries none of them, of a virtual machine or a
    // container, changes nothing, and nor does another temporary address of the same /64.
    routes.sources.insert(QStringLiteral("2001:db8::3"),
                          QStringLiteral("2001:db8:aaaa:1:9999:8888:7777:6666"));
    QVERIFY(!look.look(nodes));
    // Another hotspot that hands out the same IPv4 address: its IPv6 prefix tells it apart.
    routes.sources.insert(QStringLiteral("2001:db8::3"), QStringLiteral("2001:db8:bbbb:2::5"));
    QVERIFY(look.look(nodes));
    QVERIFY(!look.look(nodes));
    // Another IPv4 network.
    routes.sources.insert(QStringLiteral("198.51.100.2"), QStringLiteral("10.0.0.7"));
    QVERIFY(look.look(nodes));
    // KHANDAQ (rule 7): IPv6 and no route to IPv4, as with NAT64.
    routes.sources.remove(QStringLiteral("198.51.100.2"));
    QVERIFY(look.look(nodes));
    QVERIFY(look.network());
    QVERIFY(look.ipv6Only());
    // No route at all: no network, another one than before.
    routes.sources.clear();
    QVERIFY(look.look(nodes));
    QVERIFY(!look.network());
    QVERIFY(!look.ipv6Only());
    QVERIFY(!look.look(nodes));
}

void TestRestrictedNetworkMode::aSplitTunnelIsAnotherNetwork()
{
    // KHANDAQ (29.11.2026): a VPN that leaves the addresses of Russia out of its tunnel, as split
    // tunnels there do, routes the ru tier as before and the others through the tunnel. The first
    // node of each family of every tier is asked toward, in the order of the passes: a node of the
    // fast set before one listed earlier, and no other node of its tier.
    DhtServer fast = listed(2, DhtServer::Tier::Ru, QStringLiteral("192.0.2.2"),
                            QStringLiteral("2001:db8:1::2"));
    fast.fast = true;
    const QList<DhtServer> nodes{
        listed(1, DhtServer::Tier::Ru, QStringLiteral("192.0.2.1"),
               QStringLiteral("2001:db8:1::1")),
        fast,
        listed(3, DhtServer::Tier::Other, QStringLiteral("198.51.100.3"),
               QStringLiteral("2001:db8:3::3")),
        listed(4, DhtServer::Tier::Hosting, QStringLiteral("203.0.113.4"), QString())};
    Routes routes;
    const QString lan = QStringLiteral("192.168.1.20");
    const QString lanIpv6 = QStringLiteral("2001:db8:aaaa:1::20");
    routes.sources.insert(QStringLiteral("192.0.2.2"), lan);
    routes.sources.insert(QStringLiteral("2001:db8:1::2"), lanIpv6);
    routes.sources.insert(QStringLiteral("198.51.100.3"), lan);
    routes.sources.insert(QStringLiteral("2001:db8:3::3"), lanIpv6);
    routes.sources.insert(QStringLiteral("203.0.113.4"), lan);
    NetworkLook look = routes.look();
    QVERIFY(!look.look(nodes));
    QVERIFY(look.network());
    QVERIFY(!look.ipv6Only());
    QCOMPARE(routes.asked,
             (QStringList{QStringLiteral("192.0.2.2"), QStringLiteral("2001:db8:1::2"),
                          QStringLiteral("198.51.100.3"), QStringLiteral("2001:db8:3::3"),
                          QStringLiteral("203.0.113.4")}));

    // The tunnel comes up: the ru tier goes the way it went.
    const QString tunnel = QStringLiteral("10.8.0.2");
    routes.sources.insert(QStringLiteral("198.51.100.3"), tunnel);
    routes.sources.insert(QStringLiteral("2001:db8:3::3"), QStringLiteral("2001:db8:ffff:8::2"));
    routes.sources.insert(QStringLiteral("203.0.113.4"), tunnel);
    QVERIFY(look.look(nodes));
    QVERIFY(!look.look(nodes));
    // A tier alone through the tunnel is another network too.
    routes.sources.insert(QStringLiteral("198.51.100.3"), lan);
    routes.sources.insert(QStringLiteral("2001:db8:3::3"), lanIpv6);
    QVERIFY(look.look(nodes));
    // It goes down.
    routes.sources.insert(QStringLiteral("203.0.113.4"), lan);
    QVERIFY(look.look(nodes));
    QVERIFY(!look.look(nodes));
    QVERIFY(look.network());
}

void TestRestrictedNetworkMode::anIpv4RouteTowardAnyTierIsNoIpv6OnlyNetwork()
{
    // KHANDAQ (29.11.2026, rule 7): IPv6-only is no route toward any of the IPv4 nodes asked, of
    // whatever tier: a VPN may carry the IPv4 of some tiers alone.
    const QList<DhtServer> nodes{
        listed(1, DhtServer::Tier::Ru, QStringLiteral("192.0.2.1"),
               QStringLiteral("2001:db8:1::1")),
        listed(3, DhtServer::Tier::Other, QStringLiteral("198.51.100.3"),
               QStringLiteral("2001:db8:3::3"))};
    Routes routes;
    routes.sources.insert(QStringLiteral("2001:db8:1::1"), QStringLiteral("2001:db8:aaaa:1::20"));
    routes.sources.insert(QStringLiteral("2001:db8:3::3"), QStringLiteral("2001:db8:aaaa:1::20"));
    routes.sources.insert(QStringLiteral("198.51.100.3"), QStringLiteral("10.8.0.2"));
    NetworkLook look = routes.look();
    QVERIFY(!look.look(nodes));
    QVERIFY(look.network());
    QVERIFY(!look.ipv6Only());
    // No IPv4 route of any tier left.
    routes.sources.remove(QStringLiteral("198.51.100.3"));
    QVERIFY(look.look(nodes));
    QVERIFY(look.network());
    QVERIFY(look.ipv6Only());
}

void TestRestrictedNetworkMode::aListWithoutAFamilyAsksNothingOfIt()
{
    // Nothing listed on IPv4: the route there is not known, so the network is not IPv6-only.
    Routes routes;
    routes.sources.insert(QStringLiteral("2001:db8::4"), QStringLiteral("2001:db8:cccc:3::1"));
    NetworkLook look = routes.look();
    QVERIFY(!look.look(
        {listed(4, DhtServer::Tier::Ru, QString(), QStringLiteral("2001:db8::4"))}));
    QVERIFY(look.network());
    QVERIFY(!look.ipv6Only());
    QCOMPARE(routes.asked, QStringList{QStringLiteral("2001:db8::4")});
    // A list of names alone asks nothing toward: without an address of its own the system has
    // no network.
    NetworkLook names = routes.look();
    QVERIFY(!names.look(
        {listed(5, DhtServer::Tier::Ru, QStringLiteral("tox.example.org"), QString())}));
    QVERIFY(!names.network());
    QCOMPARE(routes.asked.size(), 1);
}

/**
 * KHANDAQ (29.11.2026, review): a list of names alone, as a person may write their own, asks no
 * route: the system's own addresses tell whether there is a network and which one, so the mode
 * comes and goes on it as on a list of addresses.
 */
void TestRestrictedNetworkMode::aListOfNamesAloneGoesByTheSystemsOwnAddresses()
{
    Routes routes;
    routes.own = QStringList{QStringLiteral("198.51.100.20")};
    NetworkLook look = routes.look();
    const QList<DhtServer> names{
        listed(5, DhtServer::Tier::Ru, QStringLiteral("tox.example.org"), QString()),
        listed(6, DhtServer::Tier::Other, QStringLiteral("node.example.net"),
               QStringLiteral("node6.example.net"))};
    QVERIFY(!look.look(names));
    QVERIFY(look.network());
    QVERIFY(!look.ipv6Only());
    // Another address of its own is another network.
    routes.own = QStringList{QStringLiteral("2001:db8:aaaa:1::/64")};
    QVERIFY(look.look(names));
    QVERIFY(look.network());
    QVERIFY(!look.look(names));
    // None is no network, and one coming back is another.
    routes.own.clear();
    QVERIFY(look.look(names));
    QVERIFY(!look.network());
    routes.own = QStringList{QStringLiteral("198.51.100.20")};
    QVERIFY(look.look(names));
    QVERIFY(look.network());
    QVERIFY(routes.asked.isEmpty());
    // An empty list is none of names: it knows no network, as before.
    NetworkLook empty = routes.look();
    QVERIFY(!empty.look({}));
    QVERIFY(!empty.network());
}

void TestRestrictedNetworkMode::theSystemSourceOfALoopbackRouteIsNone()
{
    // A loopback source is what a BSD system gives where no route goes.
    QVERIFY(NetworkLook::systemSourceToward(QHostAddress(QHostAddress::LocalHost)).isNull());
    QVERIFY(NetworkLook::systemSourceToward(QHostAddress()).isNull());
}

void TestRestrictedNetworkMode::theSummarySaysTheModeAndThePace()
{
    Mode mode;
    QCOMPARE(mode.summary(0), QStringLiteral("no episodes=0"));
    mode.update(true, false, 0);
    mode.pace(0, 0.0);
    mode.update(true, false, Mode::triggerMs);
    const qint64 now = Mode::triggerMs + 10 * second;
    // The pass at 0 with the earliest draw: the next slow one was due at 2 minutes.
    QCOMPARE(mode.summary(now),
             QStringLiteral("yes for=10s episodes=1 pace=slow next_pass_in=0s"));
    mode.pace(now, 1.0);
    QCOMPARE(mode.summary(now + 55 * second),
             QStringLiteral("yes for=1m05s episodes=1 pace=slow next_pass_in=4m05s"));
    mode.resume(Resume::Manual, now + minute);
    QCOMPARE(mode.summary(now + minute + second),
             QStringLiteral("yes for=1m11s episodes=1 pace=full for=2m59s"));
    mode.update(true, true, now + 2 * minute);
    QCOMPARE(mode.summary(now + 2 * minute), QStringLiteral("no episodes=1"));
}

void TestRestrictedNetworkMode::aGapIsASleepWithTheWindowInFrontOrNot()
{
    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 22): the window elsewhere, or only the icon
    // in the tray: the first turn of the loop after the sleep is the wake, once.
    WakeWatch watch;
    QVERIFY(!watch.turn(0));
    QVERIFY(!watch.turn(50));
    QVERIFY(watch.turn(50 + WakeWatch::sleepGapMs));
    QVERIFY(!watch.turn(100 + WakeWatch::sleepGapMs));
    QVERIFY(watch.turn(8 * 60 * minute));
    QVERIFY(!watch.turn(8 * 60 * minute + 50));
}

void TestRestrictedNetworkMode::aShortGapOrAClockSetBackIsNoSleep()
{
    WakeWatch watch;
    QVERIFY(!watch.turn(0));
    QVERIFY(!watch.turn(WakeWatch::sleepGapMs - 1));
    // The clock set back an hour.
    QVERIFY(!watch.turn(WakeWatch::sleepGapMs - 1 - 60 * minute));
    QVERIFY(!watch.turn(WakeWatch::sleepGapMs - 60 * minute));
}

void TestRestrictedNetworkMode::aSignOfTheSystemAndAGapWithinAMinuteAreOneWake()
{
    // KHANDAQ (29.11.2026, C11, rule 23): the system's word and the gap of the loop come in either
    // order, the system's more than once on Windows, one for each window: one wake.
    const qint64 wake = 8 * 60 * minute;
    WakeWatch systemFirst;
    QVERIFY(!systemFirst.turn(0));
    QVERIFY(systemFirst.woke(wake));
    QVERIFY(systemFirst.turn(wake + 50));
    QVERIFY(!systemFirst.woke(wake + 50));
    QVERIFY(!systemFirst.woke(wake + 2 * second));
    QVERIFY(!systemFirst.woke(wake + WakeWatch::sameWakeMs - 1));

    WakeWatch gapFirst;
    QVERIFY(!gapFirst.turn(0));
    QVERIFY(gapFirst.turn(wake));
    QVERIFY(gapFirst.woke(wake));
    QVERIFY(!gapFirst.woke(wake + 30 * second));
    // The clock set back a little after the wake, as a time server may: still that wake.
    QVERIFY(!gapFirst.woke(wake - 5 * second));
    QVERIFY(!gapFirst.woke(wake + 55 * second));
    // A minute after the first sign, however close the last one, the next is another wake: the
    // computer slept again, which the wall clock counts.
    QVERIFY(gapFirst.woke(wake + WakeWatch::sameWakeMs));
    QVERIFY(!gapFirst.woke(wake + WakeWatch::sameWakeMs + second));
}

QTEST_GUILESS_MAIN(TestRestrictedNetworkMode)
#include "restrictednetworkmode_test.moc"
