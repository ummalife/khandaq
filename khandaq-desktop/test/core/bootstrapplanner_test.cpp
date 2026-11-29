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

#include "src/core/bootstrapplanner.h"

#include <QtTest/QtTest>

using Tier = DhtServer::Tier;
using Pass = BootstrapPlanner::Pass;
using Link = BootstrapPlanner::Link;

namespace {
DhtServer node(int key, Tier tier, quint32 asn, const QString& ipv4, const QString& ipv6,
               std::vector<uint16_t> ports, bool udp = true, bool fast = false)
{
    DhtServer made;
    made.statusUdp = udp;
    made.statusTcp = !ports.empty();
    made.ipv4 = ipv4;
    made.ipv6 = ipv6;
    made.publicKey = ToxPk(QString::number(key, 16).rightJustified(64, QLatin1Char('0')));
    made.udpPort = 33445;
    made.tcpPorts = std::move(ports);
    made.tier = tier;
    made.asn = asn;
    made.fast = fast;
    return made;
}

/** The relays of a pass as "host port". */
QStringList relaysOf(const Pass& pass)
{
    QStringList said;
    for (const BootstrapPlanner::Target& target : pass.relays) {
        said << target.host + QLatin1Char(' ') + QString::number(target.port);
    }
    return said;
}

QStringList udpOf(const Pass& pass)
{
    QStringList said;
    for (const BootstrapPlanner::Target& target : pass.udp) {
        said << target.host;
    }
    return said;
}

/** An address of the documentation block 198.51.100.0/24. */
QString ip(int last)
{
    return QStringLiteral("198.51.100.%1").arg(last);
}

Link linkTo(const QString& host, quint16 port)
{
    Link link;
    link.host = host;
    link.port = port;
    return link;
}

/** Three relays toxcore holds that the list does not have: frozen ones, as far as a pass knows. */
std::vector<Link> threeUnlisted()
{
    return {linkTo(QStringLiteral("203.0.113.7"), 443), linkTo(QStringLiteral("203.0.113.8"), 443),
            linkTo(QStringLiteral("203.0.113.9"), 443)};
}

constexpr qint64 afterJudging = BootstrapPlanner::judgedAfterMs + 1000;
} // namespace

/**
 * The bootstrap of every pass by the rules of docs/NETWORK.md ("Bootstrap list, tiers and the fast
 * set"): which relays and ports, in which order, how many, which rest, and where UDP goes.
 */
class TestBootstrapPlanner : public QObject
{
    Q_OBJECT

private slots:
    void portsGoRoundPassByPass();
    void familiesTakeTurnsOnRuAndOtherNodes();
    void hostingNodesKeepToOneFamily();
    void atMostSixNewRelaysAndTwoOfOneNetwork();
    void aRelayOnItsWayIsNotAddedAgain();
    void aRelayThatFailedTwoPassesRestsFiveMinutes();
    void startingOverEndsTheRestsButKeepsTheTurnsOfPorts();
    void connectedRelaysDoNotStopNewOnes();
    void anOnlineNodeAddsNoRelayBesideThreeConnected();
    void relaysBesideThreeConnectedCountNoFailureAndTakeTurns();
    void aPassNeverEndsWithoutATcpCandidate();
    void restingRelaysComeWhileARelayIsConnected();
    void consecutiveFallbackPassesReachEveryRestingRelay();
    void handshakesOfTheNetworkBeforeLeaveTheBudget();
    void aWakeStartsOverAtMostOncePerFiveMinutes();
    void aDesktopWakeStartsOverAsANewNetworkEveryTime();
    void onlineNoPassDropsTheRelaysThatStall();
    void aDroppedRelayRestsFiveMinutesAndIsNotWaitedFor();
    void aDroppedRelayFailsTwoPassesAgainBeforeItRests();
    void aRelayIsJudgedFifteenSecondsAfterItsAdd();
    void tierOrderWithTheFastSetFirst();
    void aListWithoutFastNodesGetsAFastSet();
    void aSlowPassAsksTheFastSetOnly();
    void emptyPortsAreNeverARelay();
    void udpGoesToRuAndOtherFirstAndToTwoHostingNodesByTurns();
    void anIpv6OnlyNetworkAsksEveryNodeOnIpv6();
    void aProxyTakesIpv4WhereANodeHasIt();
    void namesNeverReachToxcore();
    void connectedRelaysAreKnownByTheirAddress();
    void passesComeWithinThirtyPercentOfFifteenSeconds();
};

void TestBootstrapPlanner::portsGoRoundPassByPass()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Hosting, 64500, ip(1), QString(), {443, 3389, 33445})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    qint64 now = 0;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, now)),
             QStringList{QStringLiteral("198.51.100.1 443")});
    now += afterJudging;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, now)),
             QStringList{QStringLiteral("198.51.100.1 3389")});
    // Connected: nothing to add, and its failure is forgotten.
    now += afterJudging;
    QVERIFY(planner.plan(nodes, {linkTo(QStringLiteral("198.51.100.1"), 3389)}, options, now)
                .relays.empty());
    // KHANDAQ (28.11.2026, liveness rule 12): dropped, toxcore connects it again to the same
    // address by itself, holding its key: a pass adds it only once that had its time.
    now += afterJudging;
    const Pass dropped = planner.plan(nodes, {}, options, now);
    QVERIFY(dropped.relays.empty());
    QCOMPARE(dropped.settling, 1);
    // Then the next port, and round to the first one.
    now += afterJudging;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, now)),
             QStringList{QStringLiteral("198.51.100.1 33445")});
    now += afterJudging;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, now)),
             QStringList{QStringLiteral("198.51.100.1 443")});

    // The same list and the same answers give the same passes: nothing is left to chance.
    BootstrapPlanner again;
    QCOMPARE(relaysOf(again.plan(nodes, {}, options, 0)),
             QStringList{QStringLiteral("198.51.100.1 443")});
}

void TestBootstrapPlanner::familiesTakeTurnsOnRuAndOtherNodes()
{
    const QList<DhtServer> nodes{node(1, Tier::Ru, 64500, QStringLiteral("198.51.100.1"),
                                      QStringLiteral("2001:db8::1"), {3389, 33445})};
    const Link connected = linkTo(QStringLiteral("198.51.100.1"), 3389);
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QStringList seen;
    qint64 now = 0;
    // Every third pass finds it connected, so it never fails two passes in a row; once dropped,
    // toxcore has a pass to connect it again first.
    for (int pass = 0; pass < 11; ++pass, now += afterJudging) {
        const bool linked = pass % 3 == 2;
        const std::vector<Link> links = linked ? std::vector<Link>{connected} : std::vector<Link>{};
        seen << relaysOf(planner.plan(nodes, links, options, now));
    }
    // Each family has each port, the families one after the other.
    QCOMPARE(seen, (QStringList{QStringLiteral("198.51.100.1 3389"),
                                QStringLiteral("2001:db8::1 3389"),
                                QStringLiteral("198.51.100.1 33445"),
                                QStringLiteral("2001:db8::1 33445"),
                                QStringLiteral("198.51.100.1 3389")}));

    // Without IPv6 the ports alone go round.
    BootstrapPlanner ipv4Only;
    options.ipv6 = false;
    QCOMPARE(relaysOf(ipv4Only.plan(nodes, {}, options, 0)),
             QStringList{QStringLiteral("198.51.100.1 3389")});
    QCOMPARE(relaysOf(ipv4Only.plan(nodes, {}, options, afterJudging)),
             QStringList{QStringLiteral("198.51.100.1 33445")});
}

void TestBootstrapPlanner::hostingNodesKeepToOneFamily()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Hosting, 64500, QStringLiteral("198.51.100.1"), QStringLiteral("2001:db8::1"),
             {443}),
        node(2, Tier::Hosting, 64501, QString(), QStringLiteral("2001:db8::2"), {443})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, 0)),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("2001:db8::2 443")}));
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, afterJudging)),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("2001:db8::2 443")}));

    // A node of IPv6 alone is of no use while toxcore runs without IPv6.
    BootstrapPlanner ipv4Only;
    options.ipv6 = false;
    QCOMPARE(relaysOf(ipv4Only.plan(nodes, {}, options, 0)),
             QStringList{QStringLiteral("198.51.100.1 443")});
}

void TestBootstrapPlanner::atMostSixNewRelaysAndTwoOfOneNetwork()
{
    QList<DhtServer> nodes;
    for (int i = 1; i <= 4; ++i) {
        nodes << node(i, Tier::Other, 64500, ip(i), QString(), {443});
    }
    for (int i = 5; i <= 7; ++i) {
        nodes << node(i, Tier::Other, 64501, ip(i), QString(), {443});
    }
    // Without an ASN each node is a network of its own.
    for (int i = 8; i <= 10; ++i) {
        nodes << node(i, Tier::Other, 0, ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    const Pass first = planner.plan(nodes, {}, BootstrapPlanner::Options(), 0);
    QCOMPARE(static_cast<int>(first.relays.size()), BootstrapPlanner::relaysPerPass);
    QCOMPARE(relaysOf(first),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443"),
                          QStringLiteral("198.51.100.5 443"), QStringLiteral("198.51.100.6 443"),
                          QStringLiteral("198.51.100.8 443"), QStringLiteral("198.51.100.9 443")}));
}

void TestBootstrapPlanner::aRelayOnItsWayIsNotAddedAgain()
{
    QList<DhtServer> nodes;
    for (int i = 1; i <= 4; ++i) {
        nodes << node(i, Tier::Other, 64500, ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    const Pass first = planner.plan(nodes, {}, options, 0);
    QCOMPARE(relaysOf(first),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443")}));
    QCOMPARE(first.settling, 0);
    // KHANDAQ (28.11.2026, rule 3): a second pass a moment later. toxcore still holds the first two
    // keys, and their handshakes hold the 2 of their network: the pass adds none.
    const Pass second = planner.plan(nodes, {}, options, 1000);
    QVERIFY(second.relays.empty());
    // KHANDAQ (28.11.2026, C10): "Copy diagnostics" says how many were still on their way.
    QCOMPARE(second.settling, 2);
    // Another network: those handshakes went with the old one and hold nothing, but they are not
    // added again while toxcore holds them (rule 12). The pass goes to the next ones.
    planner.startOver(1500, true);
    const Pass third = planner.plan(nodes, {}, options, 2000);
    QCOMPARE(relaysOf(third),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443")}));
    QCOMPARE(third.settling, 0);
    QVERIFY(planner.plan(nodes, {}, options, 3000).relays.empty());
    // Once toxcore had the time for their handshakes, the first two come again, on their next port
    // if they had one.
    const Pass fourth = planner.plan(nodes, {}, options, 2000 + afterJudging);
    QCOMPARE(relaysOf(fourth),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443")}));
    QCOMPARE(fourth.settling, 0);
}

void TestBootstrapPlanner::aRelayThatFailedTwoPassesRestsFiveMinutes()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Ru, 64500, QStringLiteral("198.51.100.1"), QString(), {3389, 33445}),
        node(2, Tier::Hosting, 64501, QStringLiteral("198.51.100.2"), QString(), {443}),
        node(3, Tier::Other, 64502, ip(3), QString(), {443})};
    // The third is connected all along, and the node online through it: no pass takes a resting
    // one (rule 11 is for a node offline).
    const std::vector<Link> links{linkTo(ip(3), 443)};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    options.online = true;
    qint64 now = 0;
    QCOMPARE(planner.plan(nodes, links, options, now).relays.size(), size_t{2});
    now += afterJudging;
    const Pass second = planner.plan(nodes, links, options, now);
    QCOMPARE(second.relays.size(), size_t{2});
    QCOMPARE(second.resting, 0);
    // The second failed pass: both rest, and the pass has no relay left to add.
    now += afterJudging;
    const qint64 restStart = now;
    const Pass third = planner.plan(nodes, links, options, now);
    QVERIFY(third.relays.empty());
    QCOMPARE(third.resting, 2);
    // UDP goes on all the same.
    QVERIFY(!third.udp.empty());
    const qint64 restEnd = restStart + BootstrapPlanner::restMs;
    QVERIFY(planner.plan(nodes, links, options, restEnd - 1).relays.empty());
    const Pass rested = planner.plan(nodes, links, options, restEnd);
    QCOMPARE(rested.resting, 0);
    QCOMPARE(relaysOf(rested), (QStringList{QStringLiteral("198.51.100.1 3389"),
                                            QStringLiteral("198.51.100.2 443")}));
}

void TestBootstrapPlanner::startingOverEndsTheRestsButKeepsTheTurnsOfPorts()
{
    const QList<DhtServer> nodes{node(1, Tier::Ru, 64500, ip(1), QString(), {443, 3389, 33445}),
                                 node(2, Tier::Other, 64501, ip(2), QString(), {443})};
    // The second is connected all along and the node online, so the first rests once it failed
    // twice, and no pass takes it while it rests.
    const std::vector<Link> links{linkTo(ip(2), 443)};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    options.online = true;
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, 0)),
             QStringList{QStringLiteral("198.51.100.1 443")});
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, afterJudging)),
             QStringList{QStringLiteral("198.51.100.1 3389")});
    const Pass resting = planner.plan(nodes, links, options, 2 * afterJudging);
    QCOMPARE(resting.resting, 1);
    QCOMPARE(resting.number, 2);
    // KHANDAQ (28.11.2026, liveness rule 13): another network, the window after a sleep or
    // Connect again: no rest, and the passes count from 0. The relay goes on to its next port, as
    // on Android and iOS: starting over often, as wakes do, never holds it on a blocked one.
    planner.startOver(2 * afterJudging + 500, true);
    const Pass next = planner.plan(nodes, links, options, 2 * afterJudging + 500);
    QCOMPARE(next.resting, 0);
    QCOMPARE(next.number, 0);
    QCOMPARE(relaysOf(next), QStringList{QStringLiteral("198.51.100.1 33445")});
}

void TestBootstrapPlanner::connectedRelaysDoNotStopNewOnes()
{
    // KHANDAQ (28.11.2026, liveness rule 10): three relays connected, of two networks, and yet
    // the node is offline. A relay can finish its handshake and then freeze: a pass still adds
    // up to 2, from networks none of the connected ones is in.
    QList<DhtServer> nodes;
    for (int i = 1; i <= 3; ++i) {
        nodes << node(i, Tier::Hosting, 64500, ip(i), QString(), {443});
    }
    nodes << node(4, Tier::Hosting, 64501, ip(4), QString(), {443})
          << node(5, Tier::Hosting, 64501, ip(5), QString(), {443})
          << node(6, Tier::Other, 64502, ip(6), QString(), {443})
          << node(7, Tier::Ru, 64503, ip(7), QString(), {443})
          << node(8, Tier::Ru, 64504, ip(8), QString(), {443});
    const std::vector<Link> links{linkTo(ip(1), 443), linkTo(ip(2), 443), linkTo(ip(4), 443)};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, 0)),
             (QStringList{QStringLiteral("198.51.100.7 443"), QStringLiteral("198.51.100.8 443")}));
    // The next pass, the next network none of them is in.
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, 1000)),
             QStringList{QStringLiteral("198.51.100.6 443")});

    // Relays toxcore found elsewhere name no network: they keep none out, and still count.
    BootstrapPlanner other;
    QCOMPARE(relaysOf(other.plan(nodes, threeUnlisted(), options, 0)),
             (QStringList{QStringLiteral("198.51.100.7 443"), QStringLiteral("198.51.100.8 443")}));
    // Fewer than 3 connected leave a pass its 6 (rule 3).
    BootstrapPlanner fewer;
    QCOMPARE(fewer.plan(nodes, {threeUnlisted().front()}, options, 0).relays.size(), size_t{6});
}

void TestBootstrapPlanner::anOnlineNodeAddsNoRelayBesideThreeConnected()
{
    // KHANDAQ (28.11.2026, liveness rule 10): toxcore keeps 3 relays it does not use and closes the
    // others once they connect: online, more would be handshakes it throws away.
    QList<DhtServer> nodes;
    for (int i = 1; i <= 5; ++i) {
        nodes << node(i, Tier::Other, 64500 + static_cast<quint32>(i), ip(i), QString(), {443});
    }
    const std::vector<Link> links{linkTo(ip(1), 443), linkTo(ip(2), 443), linkTo(ip(3), 443)};
    BootstrapPlanner::Options online;
    online.online = true;
    BootstrapPlanner planner;
    const Pass pass = planner.plan(nodes, links, online, 0);
    QVERIFY(pass.relays.empty());
    // UDP goes on all the same.
    QCOMPARE(pass.udp.size(), size_t{5});
    // Online beside 2, a pass still adds.
    BootstrapPlanner fewer;
    QCOMPARE(relaysOf(fewer.plan(nodes, {links[0], links[1]}, online, 0)),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443"),
                          QStringLiteral("198.51.100.5 443")}));
}

void TestBootstrapPlanner::relaysBesideThreeConnectedCountNoFailureAndTakeTurns()
{
    // KHANDAQ (28.11.2026, the paragraph after rule 14): offline beside 3 connected relays, toxcore
    // may close a relay that works (kill_nonused_tcp), so not connecting proves nothing: those
    // added then count no failure. They never rest, so each such pass starts after the last one
    // the pass before took, round the list.
    QList<DhtServer> nodes;
    for (int i = 4; i <= 7; ++i) {
        nodes << node(i, Tier::Other, 64500 + static_cast<quint32>(i), ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    const QStringList firstPair{QStringLiteral("198.51.100.4 443"),
                                QStringLiteral("198.51.100.5 443")};
    const QStringList secondPair{QStringLiteral("198.51.100.6 443"),
                                 QStringLiteral("198.51.100.7 443")};
    const QList<QStringList> expected{firstPair, secondPair, firstPair, secondPair, firstPair};
    for (int i = 0; i < expected.size(); ++i) {
        const Pass pass = planner.plan(nodes, threeUnlisted(), options, i * afterJudging);
        QCOMPARE(relaysOf(pass), expected[i]);
        QCOMPARE(pass.resting, 0);
    }
}

void TestBootstrapPlanner::aPassNeverEndsWithoutATcpCandidate()
{
    // KHANDAQ (28.11.2026, liveness rule 11): a TCP-only path, through a proxy or with UDP
    // blocked, where every relay fails. Nothing is connected, and once all rest nothing is on its
    // way: a pass takes the 2 whose rest ends first. One taken so that does not connect rests
    // again at once, and hands the next pass to the next ones.
    const QList<DhtServer> nodes{node(1, Tier::Hosting, 64500, ip(1), QString(), {443}),
                                 node(2, Tier::Hosting, 64501, ip(2), QString(), {443}),
                                 node(3, Tier::Hosting, 64502, ip(3), QString(), {443})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QCOMPARE(planner.plan(nodes, {}, options, 0).relays.size(), size_t{3});
    QCOMPARE(planner.plan(nodes, {}, options, afterJudging).relays.size(), size_t{3});
    const Pass allResting = planner.plan(nodes, {}, options, 2 * afterJudging);
    QCOMPARE(relaysOf(allResting),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443")}));
    QCOMPARE(allResting.resting, 1);
    // Those two rest again: now the rest of the third ends first, then the one of the first two
    // that comes first in the list.
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, 3 * afterJudging)),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.1 443")}));
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, 4 * afterJudging)),
             (QStringList{QStringLiteral("198.51.100.2 443"), QStringLiteral("198.51.100.1 443")}));
    // Those two are on their way: the next pass waits for them.
    QVERIFY(planner.plan(nodes, {}, options, 4 * afterJudging + 1000).relays.empty());

    // Online, through UDP alone, no pass takes a resting one.
    BootstrapPlanner online;
    BootstrapPlanner::Options onlineOptions;
    onlineOptions.online = true;
    online.plan(nodes, {}, onlineOptions, 0);
    online.plan(nodes, {}, onlineOptions, afterJudging);
    const Pass resting = online.plan(nodes, {}, onlineOptions, 2 * afterJudging);
    QVERIFY(resting.relays.empty());
    QCOMPARE(resting.resting, 3);
}

void TestBootstrapPlanner::restingRelaysComeWhileARelayIsConnected()
{
    // KHANDAQ (28.11.2026, liveness rule 11, review of desktop wave 1): the node is offline with a
    // relay connected, which may have frozen. Once the others rest, a pass still takes them, but
    // neither the connected one nor one of its network.
    const QList<DhtServer> nodes{node(1, Tier::Hosting, 64500, ip(1), QString(), {443}),
                                 node(2, Tier::Hosting, 64501, ip(2), QString(), {443}),
                                 node(3, Tier::Hosting, 64502, ip(3), QString(), {443}),
                                 node(4, Tier::Hosting, 64500, ip(4), QString(), {443})};
    const std::vector<Link> links{linkTo(ip(1), 443)};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    const QStringList others{QStringLiteral("198.51.100.2 443"),
                             QStringLiteral("198.51.100.3 443")};
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, 0)), others);
    QCOMPARE(relaysOf(planner.plan(nodes, links, options, afterJudging)), others);
    const Pass allResting = planner.plan(nodes, links, options, 2 * afterJudging);
    QCOMPARE(relaysOf(allResting), others);
    QCOMPARE(allResting.resting, 0);
}

void TestBootstrapPlanner::consecutiveFallbackPassesReachEveryRestingRelay()
{
    // KHANDAQ (28.11.2026, the paragraph after rule 14): three frozen relays connected, the node
    // offline, and every relay of the list resting. A relay taken while it rested counts no
    // failure beside 3 connected, and yet it rests again once it does not connect: else the same
    // pair would come back every pass for 5 minutes.
    QList<DhtServer> nodes;
    for (int i = 1; i <= 5; ++i) {
        nodes << node(i, Tier::Other, 64500 + static_cast<quint32>(i), ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    // Two failed passes with nothing connected: all rest.
    QCOMPARE(planner.plan(nodes, {}, options, 0).relays.size(), size_t{5});
    QCOMPARE(planner.plan(nodes, {}, options, afterJudging).relays.size(), size_t{5});
    const QList<QStringList> expected{
        {QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443")},
        {QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443")},
        {QStringLiteral("198.51.100.5 443"), QStringLiteral("198.51.100.1 443")},
        {QStringLiteral("198.51.100.2 443"), QStringLiteral("198.51.100.3 443")}};
    for (int i = 0; i < expected.size(); ++i) {
        const Pass pass = planner.plan(nodes, threeUnlisted(), options, (i + 2) * afterJudging);
        QCOMPARE(relaysOf(pass), expected[i]);
    }
}

void TestBootstrapPlanner::handshakesOfTheNetworkBeforeLeaveTheBudget()
{
    // KHANDAQ (28.11.2026, the paragraph after rule 14): the handshakes on their way count against
    // the 6 of a pass (rule 3); after a change of network those begun on the old one do not, and
    // count no failure, but toxcore still holds them, so they are not added again (rule 12).
    QList<DhtServer> nodes;
    for (int i = 1; i <= 8; ++i) {
        nodes << node(i, Tier::Other, 0, ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QCOMPARE(planner.plan(nodes, {}, options, 0).relays.size(), size_t{6});
    const Pass full = planner.plan(nodes, {}, options, 1000);
    QVERIFY(full.relays.empty());
    QCOMPARE(full.settling, 6);
    planner.startOver(1500, true);
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, 2000)),
             (QStringList{QStringLiteral("198.51.100.7 443"), QStringLiteral("198.51.100.8 443")}));
    // The last two are still on their way: the first ones come again, 4 of them.
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, afterJudging)),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("198.51.100.2 443"),
                          QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443")}));
    // Their handshakes of the network before counted no failure: one more failed pass, and none
    // rests.
    const Pass next = planner.plan(nodes, {}, options, 2 * afterJudging);
    QCOMPARE(next.resting, 0);
    QCOMPARE(next.relays.size(), size_t{6});
}

void TestBootstrapPlanner::aWakeStartsOverAtMostOncePerFiveMinutes()
{
    // KHANDAQ (28.11.2026, liveness rule 13): wakes can come every few seconds, and rests are what
    // take a pass past the head of the list. A change of network and Connect again start over
    // every time, and count for the 5 minutes.
    const QList<DhtServer> nodes{node(1, Tier::Hosting, 64500, ip(1), QString(), {443}),
                                 node(2, Tier::Hosting, 64501, ip(2), QString(), {443})};
    // The second is connected all along and the node online: the first rests after two failures.
    const std::vector<Link> links{linkTo(ip(2), 443)};
    BootstrapPlanner::Options options;
    options.online = true;
    BootstrapPlanner planner;
    qint64 now = 0;
    const auto restAfterTwoFailures = [&]() {
        planner.plan(nodes, links, options, now);
        now += afterJudging;
        planner.plan(nodes, links, options, now);
        now += afterJudging;
        return planner.plan(nodes, links, options, now).resting;
    };
    QCOMPARE(restAfterTwoFailures(), 1);
    now += 1000;
    const qint64 firstWake = now;
    QVERIFY(planner.wake(now));
    const Pass woken = planner.plan(nodes, links, options, now);
    QCOMPARE(woken.number, 0);
    QCOMPARE(woken.resting, 0);
    // Rested again: a wake within 5 minutes leaves the rest as it is.
    now += afterJudging;
    QCOMPARE(restAfterTwoFailures(), 1);
    now += 1000;
    QVERIFY(!planner.wake(now));
    QCOMPARE(planner.plan(nodes, links, options, now).resting, 1);
    QVERIFY(planner.wake(firstWake + BootstrapPlanner::wakeStartOverMs));
    QCOMPARE(planner.plan(nodes, links, options, firstWake + BootstrapPlanner::wakeStartOverMs)
                 .resting,
             0);
    // A change of network starts over and counts for the 5 minutes.
    now = firstWake + 2 * BootstrapPlanner::wakeStartOverMs;
    planner.startOver(now, true);
    QVERIFY(!planner.wake(now + 1000));
}

void TestBootstrapPlanner::aDesktopWakeStartsOverAsANewNetworkEveryTime()
{
    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 21): a wake of the computer starts over as on
    // a new network (Core::resumeAfterSleep), however soon after the start over before: the 5
    // minutes of rule 13 are for the wakes of the phones (wake).
    const QList<DhtServer> pair{node(1, Tier::Hosting, 64500, ip(1), QString(), {443}),
                                node(2, Tier::Hosting, 64501, ip(2), QString(), {443})};
    // The second is connected all along and the node online: the first rests after two failures.
    const std::vector<Link> links{linkTo(ip(2), 443)};
    BootstrapPlanner::Options online;
    online.online = true;
    BootstrapPlanner rested;
    qint64 now = 0;
    const auto restAfterTwoFailures = [&]() {
        rested.plan(pair, links, online, now);
        now += afterJudging;
        rested.plan(pair, links, online, now);
        now += afterJudging;
        return rested.plan(pair, links, online, now).resting;
    };
    for (int wake = 0; wake < 3; ++wake) {
        QCOMPARE(restAfterTwoFailures(), 1);
        now += 1000;
        rested.startOver(now, true);
        const Pass woken = rested.plan(pair, links, online, now);
        QCOMPARE(woken.number, 0);
        QCOMPARE(woken.resting, 0);
        now += afterJudging;
    }
    QVERIFY(now < BootstrapPlanner::wakeStartOverMs);

    // The handshakes begun before the sleep went with it: they leave the budget and count no
    // failure, and toxcore still holds them, so they are not added again (rule 12).
    QList<DhtServer> nodes;
    for (int i = 1; i <= 8; ++i) {
        nodes << node(i, Tier::Other, 0, ip(i), QString(), {443});
    }
    BootstrapPlanner planner;
    BootstrapPlanner::Options offline;
    QCOMPARE(planner.plan(nodes, {}, offline, 0).relays.size(), size_t{6});
    planner.startOver(1000, true);
    const Pass woken = planner.plan(nodes, {}, offline, 1000);
    QCOMPARE(woken.number, 0);
    QCOMPARE(woken.settling, 0);
    QCOMPARE(relaysOf(woken),
             (QStringList{QStringLiteral("198.51.100.7 443"), QStringLiteral("198.51.100.8 443")}));
    // Online in fact, beside three connected relays, the pass of a wake adds none (rule 10).
    const std::vector<Link> three{linkTo(ip(1), 443), linkTo(ip(2), 443), linkTo(ip(3), 443)};
    planner.startOver(2000, true);
    QVERIFY(planner.plan(nodes, three, online, 2000).relays.empty());
}

void TestBootstrapPlanner::onlineNoPassDropsTheRelaysThatStall()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 16): offline, every pass first has toxcore drop
    // the relays that keep stalling, a slow pass of the restricted-network mode too. Online none
    // does: friends ride on those relays, and toxcore's own reconnect is right then.
    BootstrapPlanner::Options offline;
    QVERIFY(BootstrapPlanner::dropsStalledRelays(offline));
    BootstrapPlanner::Options slow;
    slow.fastOnly = true;
    QVERIFY(BootstrapPlanner::dropsStalledRelays(slow));
    BootstrapPlanner::Options online;
    online.online = true;
    QVERIFY(!BootstrapPlanner::dropsStalledRelays(online));
    online.fastOnly = true;
    QVERIFY(!BootstrapPlanner::dropsStalledRelays(online));
}

void TestBootstrapPlanner::aDroppedRelayRestsFiveMinutesAndIsNotWaitedFor()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 17): toxcore dropped two relays that kept
    // stalling, one the last pass found connected and one on its way as far as a pass knows. Each
    // rests 5 minutes from then, as one that failed 2 passes, and no pass waits for either: toxcore
    // holds them no more. Then each comes back on its next address.
    const QList<DhtServer> nodes{node(1, Tier::Ru, 64500, ip(1), QString(), {443, 3389}),
                                 node(2, Tier::Other, 64501, ip(2), QString(), {443}),
                                 node(3, Tier::Hosting, 64502, ip(3), QString(), {443})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options offline;
    QCOMPARE(planner.plan(nodes, {}, offline, 0).relays.size(), size_t{3});
    QCOMPARE(planner.plan(nodes, {linkTo(ip(1), 443)}, offline, 1000).settling, 2);
    const qint64 droppedAtMs = 2000;
    planner.dropped({nodes[0].publicKey, nodes[1].publicKey}, droppedAtMs);
    const Pass next = planner.plan(nodes, {}, offline, droppedAtMs);
    QCOMPARE(next.settling, 1);
    QCOMPARE(next.resting, 2);
    QVERIFY(next.relays.empty());

    // From then on the node is online through the third: no pass takes a resting relay early
    // (rule 11 is for a node offline).
    BootstrapPlanner::Options online;
    online.online = true;
    const std::vector<Link> third{linkTo(ip(3), 443)};
    const qint64 restEndMs = droppedAtMs + BootstrapPlanner::restMs;
    const Pass resting = planner.plan(nodes, third, online, restEndMs - 1);
    QVERIFY(resting.relays.empty());
    QCOMPARE(resting.resting, 2);
    const Pass rested = planner.plan(nodes, third, online, restEndMs);
    QCOMPARE(rested.resting, 0);
    QCOMPARE(relaysOf(rested), (QStringList{QStringLiteral("198.51.100.1 3389"),
                                            QStringLiteral("198.51.100.2 443")}));
}

void TestBootstrapPlanner::aDroppedRelayFailsTwoPassesAgainBeforeItRests()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 17): the rest of a dropped relay is that of one
    // that failed 2 passes, so a failure before it is forgotten: after the rest the relay rests
    // again only once it failed 2 passes anew.
    const QList<DhtServer> nodes{node(1, Tier::Ru, 64500, ip(1), QString(), {443, 3389}),
                                 node(2, Tier::Other, 64501, ip(2), QString(), {443})};
    // The second is connected all along and the node online through it: no pass takes a resting
    // relay (rule 11 is for a node offline).
    const std::vector<Link> links{linkTo(ip(2), 443)};
    BootstrapPlanner planner;
    BootstrapPlanner::Options online;
    online.online = true;
    qint64 now = 0;
    QCOMPARE(relaysOf(planner.plan(nodes, links, online, now)),
             QStringList{QStringLiteral("198.51.100.1 443")});
    // It failed a pass, and is added again on its next port.
    now += afterJudging;
    QCOMPARE(relaysOf(planner.plan(nodes, links, online, now)),
             QStringList{QStringLiteral("198.51.100.1 3389")});
    // toxcore connected it meanwhile, and dropped it for stalling.
    now += 10 * 1000;
    planner.dropped({nodes[0].publicKey}, now);
    now += BootstrapPlanner::restMs;
    QCOMPARE(relaysOf(planner.plan(nodes, links, online, now)),
             QStringList{QStringLiteral("198.51.100.1 443")});
    // One failure after the rest is not two: it goes on to its next port.
    now += afterJudging;
    const Pass once = planner.plan(nodes, links, online, now);
    QCOMPARE(once.resting, 0);
    QCOMPARE(relaysOf(once), QStringList{QStringLiteral("198.51.100.1 3389")});
    now += afterJudging;
    const Pass twice = planner.plan(nodes, links, online, now);
    QCOMPARE(twice.resting, 1);
    QVERIFY(twice.relays.empty());
}

void TestBootstrapPlanner::aRelayIsJudgedFifteenSecondsAfterItsAdd()
{
    // KHANDAQ (28.11.2026, liveness rule 12): toxcore gives a relay 10 s, in whole seconds and on a
    // later turn, and drops an add for a key it still holds. Before 15 s a pass neither adds it
    // again nor counts it as failed.
    const QList<DhtServer> nodes{node(1, Tier::Hosting, 64500, ip(1), QString(), {443, 3389}),
                                 node(2, Tier::Hosting, 64501, ip(2), QString(), {443})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    QCOMPARE(planner.plan(nodes, {}, options, 0).relays.size(), size_t{2});
    const Pass early = planner.plan(nodes, {}, options, 12 * 1000);
    QVERIFY(early.relays.empty());
    QCOMPARE(early.settling, 2);
    const Pass due = planner.plan(nodes, {}, options, BootstrapPlanner::judgedAfterMs);
    QCOMPARE(due.settling, 0);
    // One failure each: the first goes on to its next port, and neither rests.
    QCOMPARE(relaysOf(due), (QStringList{QStringLiteral("198.51.100.1 3389"),
                                         QStringLiteral("198.51.100.2 443")}));
    QCOMPARE(due.resting, 0);
}

void TestBootstrapPlanner::tierOrderWithTheFastSetFirst()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Hosting, 64501, QStringLiteral("198.51.100.1"), QString(), {443}),
        node(2, Tier::Other, 64502, QStringLiteral("198.51.100.2"), QString(), {443}),
        node(3, Tier::Ru, 64503, QStringLiteral("198.51.100.3"), QString(), {443}),
        node(4, Tier::Hosting, 64504, QStringLiteral("198.51.100.4"), QString(), {443}, true, true),
        node(5, Tier::Other, 64505, QStringLiteral("198.51.100.5"), QString(), {443}, true, true),
        node(6, Tier::Ru, 64506, QStringLiteral("198.51.100.6"), QString(), {443}, true, false)};
    QStringList order;
    for (const DhtServer* const each : BootstrapPlanner::ordered(nodes)) {
        order << each->ipv4;
    }
    // The fast set by tier, then the rest by tier, each in list order.
    QCOMPARE(order, (QStringList{QStringLiteral("198.51.100.5"), QStringLiteral("198.51.100.4"),
                                 QStringLiteral("198.51.100.3"), QStringLiteral("198.51.100.6"),
                                 QStringLiteral("198.51.100.2"), QStringLiteral("198.51.100.1")}));
    // KHANDAQ (28.11.2026, C10): the fast set is the head of that order.
    QStringList fast;
    for (const DhtServer* const each : BootstrapPlanner::fastSet(nodes)) {
        fast << each->ipv4;
    }
    QCOMPARE(fast, (QStringList{QStringLiteral("198.51.100.5"), QStringLiteral("198.51.100.4")}));
    BootstrapPlanner planner;
    QCOMPARE(relaysOf(planner.plan(nodes, {}, BootstrapPlanner::Options(), 0)),
             (QStringList{QStringLiteral("198.51.100.5 443"), QStringLiteral("198.51.100.4 443"),
                          QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.6 443"),
                          QStringLiteral("198.51.100.2 443"), QStringLiteral("198.51.100.1 443")}));
}

void TestBootstrapPlanner::aListWithoutFastNodesGetsAFastSet()
{
    // A user's list marks nothing: its first 8 relays, at most 2 of one network, one of IPv6 alone
    // too (rule 9, as amended 28.11.2026).
    QList<DhtServer> nodes;
    nodes << node(1, Tier::Other, 0, QString(), QStringLiteral("2001:db8::1"), {443});
    for (int i = 2; i <= 4; ++i) {
        nodes << node(i, Tier::Other, 64500, ip(i), QString(), {443});
    }
    nodes << node(5, Tier::Other, 0, ip(5), QString(), {}, true);
    for (int i = 6; i <= 13; ++i) {
        nodes << node(i, Tier::Other, 0, ip(i), QString(), {443});
    }
    QStringList order;
    for (const DhtServer* const each : BootstrapPlanner::ordered(nodes)) {
        order << (each->ipv4.isEmpty() ? each->ipv6 : each->ipv4);
    }
    QCOMPARE(order.mid(0, 8),
             (QStringList{QStringLiteral("2001:db8::1"), QStringLiteral("198.51.100.2"),
                          QStringLiteral("198.51.100.3"), QStringLiteral("198.51.100.6"),
                          QStringLiteral("198.51.100.7"), QStringLiteral("198.51.100.8"),
                          QStringLiteral("198.51.100.9"), QStringLiteral("198.51.100.10")}));
    QCOMPARE(order.mid(8),
             (QStringList{QStringLiteral("198.51.100.4"), QStringLiteral("198.51.100.5"),
                          QStringLiteral("198.51.100.11"), QStringLiteral("198.51.100.12"),
                          QStringLiteral("198.51.100.13")}));
    QStringList fast;
    for (const DhtServer* const each : BootstrapPlanner::fastSet(nodes)) {
        fast << (each->ipv4.isEmpty() ? each->ipv6 : each->ipv4);
    }
    QCOMPARE(fast, order.mid(0, 8));
}

/**
 * KHANDAQ (28.11.2026, C5): a slow pass of the restricted-network mode asks the fast set only,
 * relays and UDP alike; a list without a fast set asks every node, so the passes never stop.
 */
void TestBootstrapPlanner::aSlowPassAsksTheFastSetOnly()
{
    const QList<DhtServer> nodes{node(1, Tier::Hosting, 64501, ip(1), QString(), {443}),
                                 node(2, Tier::Other, 64502, ip(2), QString(), {443}),
                                 node(3, Tier::Ru, 64503, ip(3), QString(), {443}, true, true),
                                 node(4, Tier::Other, 64504, ip(4), QString(), {443}, true, true)};
    BootstrapPlanner::Options slow;
    slow.fastOnly = true;
    BootstrapPlanner planner;
    const Pass pass = planner.plan(nodes, {}, slow, 0);
    QCOMPARE(relaysOf(pass),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443")}));
    QCOMPARE(udpOf(pass), (QStringList{ip(3), ip(4)}));
    // The next slow pass goes on with the ports of the fast set.
    QCOMPARE(relaysOf(planner.plan(nodes, {}, slow, afterJudging)),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443")}));

    // At full speed the same list asks every node.
    BootstrapPlanner full;
    const Pass all = full.plan(nodes, {}, BootstrapPlanner::Options(), 0);
    QCOMPARE(relaysOf(all),
             (QStringList{QStringLiteral("198.51.100.3 443"), QStringLiteral("198.51.100.4 443"),
                          QStringLiteral("198.51.100.2 443"), QStringLiteral("198.51.100.1 443")}));
    QCOMPARE(udpOf(all), (QStringList{ip(3), ip(4), ip(2), ip(1)}));

    // A list of UDP nodes alone has no fast set: a slow pass asks every node all the same.
    const QList<DhtServer> udpOnly{node(5, Tier::Other, 64505, ip(5), QString(), {}),
                                   node(6, Tier::Ru, 64506, ip(6), QString(), {})};
    QVERIFY(BootstrapPlanner::fastSet(udpOnly).empty());
    BootstrapPlanner udpPlanner;
    QCOMPARE(udpOf(udpPlanner.plan(udpOnly, {}, slow, 0)), (QStringList{ip(6), ip(5)}));
}

void TestBootstrapPlanner::emptyPortsAreNeverARelay()
{
    DhtServer saysTcp =
        node(1, Tier::Ru, 64500, QStringLiteral("198.51.100.1"), QString(), {}, true);
    // The list says TCP works but names no port: qTox took a random one of none.
    saysTcp.statusTcp = true;
    DhtServer saysNoTcp =
        node(2, Tier::Other, 64501, QStringLiteral("198.51.100.2"), QString(), {443}, true);
    saysNoTcp.statusTcp = false;
    const QList<DhtServer> nodes{saysTcp, saysNoTcp};
    QVERIFY(!BootstrapPlanner::isRelay(saysTcp));
    QVERIFY(!BootstrapPlanner::isRelay(saysNoTcp));
    BootstrapPlanner planner;
    for (int pass = 0; pass < 4; ++pass) {
        const Pass planned =
            planner.plan(nodes, {}, BootstrapPlanner::Options(), pass * afterJudging);
        QVERIFY(planned.relays.empty());
        // They still take UDP bootstrap.
        QCOMPARE(udpOf(planned),
                 (QStringList{QStringLiteral("198.51.100.1"), QStringLiteral("198.51.100.2")}));
    }
}

void TestBootstrapPlanner::udpGoesToRuAndOtherFirstAndToTwoHostingNodesByTurns()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Hosting, 64501, QStringLiteral("198.51.100.1"), QStringLiteral("2001:db8::1"),
             {443}),
        node(2, Tier::Hosting, 64502, QStringLiteral("198.51.100.2"), QString(), {443}),
        node(3, Tier::Ru, 64503, ip(3), QStringLiteral("2001:db8::3"), {3389}),
        node(4, Tier::Hosting, 64504, QStringLiteral("198.51.100.4"), QString(), {443}),
        // No UDP at the scan: no UDP bootstrap.
        node(5, Tier::Other, 64505, QStringLiteral("198.51.100.5"), QStringLiteral("2001:db8::5"),
             {443}, false),
        node(6, Tier::Other, 64506, ip(6), QStringLiteral("2001:db8::6"), {}),
        node(7, Tier::Hosting, 64507, QStringLiteral("198.51.100.7"), QString(), {443})};
    BootstrapPlanner planner;
    BootstrapPlanner::Options options;
    const QStringList near{QStringLiteral("198.51.100.3"), QStringLiteral("2001:db8::3"),
                           QStringLiteral("198.51.100.6"), QStringLiteral("2001:db8::6")};
    QCOMPARE(udpOf(planner.plan(nodes, {}, options, 0)),
             (near + QStringList{QStringLiteral("198.51.100.1"), QStringLiteral("198.51.100.2")}));
    QCOMPARE(udpOf(planner.plan(nodes, {}, options, 1)),
             (near + QStringList{QStringLiteral("198.51.100.4"), QStringLiteral("198.51.100.7")}));
    QCOMPARE(udpOf(planner.plan(nodes, {}, options, 2)),
             (near + QStringList{QStringLiteral("198.51.100.1"), QStringLiteral("198.51.100.2")}));

    BootstrapPlanner ipv4Only;
    options.ipv6 = false;
    QCOMPARE(udpOf(ipv4Only.plan(nodes, {}, options, 0)),
             (QStringList{QStringLiteral("198.51.100.3"), QStringLiteral("198.51.100.6"),
                          QStringLiteral("198.51.100.1"), QStringLiteral("198.51.100.2")}));
    // The UDP port of the node, whatever its TCP ports.
    for (const BootstrapPlanner::Target& target : ipv4Only.plan(nodes, {}, options, 1).udp) {
        QCOMPARE(target.port, quint16{33445});
    }
}

void TestBootstrapPlanner::anIpv6OnlyNetworkAsksEveryNodeOnIpv6()
{
    // KHANDAQ (28.11.2026, rule 7): IPv6 and no route to IPv4, as with NAT64. toxcore makes no
    // NAT64 address of an IPv4 literal: every node is asked on IPv6, hosting ones too, and a node
    // of IPv4 alone is left out.
    const QList<DhtServer> nodes{
        node(1, Tier::Ru, 64500, ip(1), QStringLiteral("2001:db8::1"), {443, 3389}),
        node(2, Tier::Other, 64501, ip(2), QString(), {443}),
        node(3, Tier::Hosting, 64502, ip(3), QStringLiteral("2001:db8::3"), {443}),
        node(4, Tier::Hosting, 64503, ip(4), QStringLiteral("2001:db8::4"), {443}),
        node(5, Tier::Hosting, 64504, ip(5), QString(), {443})};
    BootstrapPlanner::Options options;
    options.ipv6Only = true;
    BootstrapPlanner planner;
    const Pass first = planner.plan(nodes, {}, options, 0);
    QCOMPARE(relaysOf(first),
             (QStringList{QStringLiteral("2001:db8::1 443"), QStringLiteral("2001:db8::3 443"),
                          QStringLiteral("2001:db8::4 443")}));
    QCOMPARE(udpOf(first),
             (QStringList{QStringLiteral("2001:db8::1"), QStringLiteral("2001:db8::3"),
                          QStringLiteral("2001:db8::4")}));
    // The ports go round on the one family.
    QCOMPARE(relaysOf(planner.plan(nodes, {}, options, afterJudging)),
             (QStringList{QStringLiteral("2001:db8::1 3389"), QStringLiteral("2001:db8::3 443"),
                          QStringLiteral("2001:db8::4 443")}));

    // A slow pass of the restricted-network mode: a fast set of IPv4 alone reaches nothing here, so
    // the pass asks every node.
    QList<DhtServer> marked = nodes;
    marked[1].fast = true;
    marked[4].fast = true;
    BootstrapPlanner::Options slow = options;
    slow.fastOnly = true;
    BootstrapPlanner slowPlanner;
    QCOMPARE(relaysOf(slowPlanner.plan(marked, {}, slow, 0)), relaysOf(first));

    // toxcore without IPv6 has IPv4 alone, whatever the network.
    BootstrapPlanner::Options withoutIpv6 = options;
    withoutIpv6.ipv6 = false;
    BootstrapPlanner ipv4Planner;
    QCOMPARE(ipv4Planner.plan(nodes, {}, withoutIpv6, 0).relays.size(), size_t{5});
}

void TestBootstrapPlanner::aProxyTakesIpv4WhereANodeHasIt()
{
    // KHANDAQ (28.11.2026, rule 7, review of desktop wave 1): through a proxy, IPv4 for every node
    // that has it, IPv6 for one without, whatever the network: toxcore writes an IPv6 target into
    // an HTTP CONNECT without brackets, and a SOCKS5 proxy reaches IPv6 only with IPv6 of its own.
    const QList<DhtServer> nodes{
        node(1, Tier::Ru, 64500, ip(1), QStringLiteral("2001:db8::1"), {443, 3389}),
        node(2, Tier::Other, 64501, QString(), QStringLiteral("2001:db8::2"), {443}),
        node(3, Tier::Hosting, 64502, ip(3), QStringLiteral("2001:db8::3"), {443})};
    BootstrapPlanner::Options proxied;
    proxied.proxied = true;
    // An IPv6-only network changes nothing: the proxy reaches the nodes on a network of its own.
    proxied.ipv6Only = true;
    BootstrapPlanner planner;
    const Pass first = planner.plan(nodes, {}, proxied, 0);
    QCOMPARE(relaysOf(first),
             (QStringList{QStringLiteral("198.51.100.1 443"), QStringLiteral("2001:db8::2 443"),
                          QStringLiteral("198.51.100.3 443")}));
    QCOMPARE(udpOf(first), (QStringList{ip(1), QStringLiteral("2001:db8::2"), ip(3)}));
    // The ports go round on IPv4 alone.
    QCOMPARE(relaysOf(planner.plan(nodes, {}, proxied, afterJudging)),
             (QStringList{QStringLiteral("198.51.100.1 3389"), QStringLiteral("2001:db8::2 443"),
                          QStringLiteral("198.51.100.3 443")}));
}

void TestBootstrapPlanner::namesNeverReachToxcore()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Other, 0, QStringLiteral("tox.example.org"), QString(), {443}),
        node(2, Tier::Other, 0, QStringLiteral("198.51.100.2"), QStringLiteral("tox6.example.org"),
             {443})};
    BootstrapPlanner planner;
    const Pass pass = planner.plan(nodes, {}, BootstrapPlanner::Options(), 0);
    QCOMPARE(relaysOf(pass), QStringList{QStringLiteral("198.51.100.2 443")});
    QCOMPARE(udpOf(pass), QStringList{QStringLiteral("198.51.100.2")});
    // A literal goes in its plain form, which toxcore reads without asking DNS.
    const QList<DhtServer> spelled{
        node(3, Tier::Ru, 0, ip(3), QStringLiteral("2001:DB8:0:0::3"), {443})};
    QCOMPARE(udpOf(planner.plan(spelled, {}, BootstrapPlanner::Options(), 0)),
             (QStringList{QStringLiteral("198.51.100.3"), QStringLiteral("2001:db8::3")}));
}

void TestBootstrapPlanner::connectedRelaysAreKnownByTheirAddress()
{
    const QList<DhtServer> nodes{
        node(1, Tier::Ru, 64500, QStringLiteral("198.51.100.1"), QStringLiteral("2001:DB8:0:0::1"),
             {3389}),
        node(2, Tier::Other, 64501, QStringLiteral("198.51.100.2"), QString(), {443}),
        // Another node on the host of the second, on another port.
        node(3, Tier::Other, 64502, QStringLiteral("198.51.100.2"), QString(), {33445})};
    QCOMPARE(BootstrapPlanner::nodeOf(nodes, linkTo(QStringLiteral("2001:db8::1"), 3389)),
             &nodes[0]);
    QCOMPARE(BootstrapPlanner::nodeOf(nodes, linkTo(ip(2), 33445)), &nodes[2]);
    QCOMPARE(BootstrapPlanner::nodeOf(nodes, linkTo(ip(2), 443)), &nodes[1]);
    // On a port the list does not name (a relay of an older save): still that node.
    QCOMPARE(BootstrapPlanner::nodeOf(nodes, linkTo(ip(1), 443)), &nodes[0]);
    QVERIFY(!BootstrapPlanner::nodeOf(nodes, linkTo(QStringLiteral("203.0.113.9"), 443)));
    QVERIFY(!BootstrapPlanner::nodeOf(nodes, linkTo(QStringLiteral("<error in ipv6>"), 443)));

    BootstrapPlanner planner;
    const Pass pass = planner.plan(nodes, {linkTo(QStringLiteral("2001:db8::1"), 3389)},
                                   BootstrapPlanner::Options(), 0);
    QCOMPARE(relaysOf(pass),
             (QStringList{QStringLiteral("198.51.100.2 443"),
                          QStringLiteral("198.51.100.2 33445")}));
}

void TestBootstrapPlanner::passesComeWithinThirtyPercentOfFifteenSeconds()
{
    QCOMPARE(BootstrapPlanner::nextPassMs(0.0), qint64{10500});
    QCOMPARE(BootstrapPlanner::nextPassMs(0.5), qint64{15000});
    QCOMPARE(BootstrapPlanner::nextPassMs(0.75), qint64{17250});
    QVERIFY(BootstrapPlanner::nextPassMs(0.999999) <= 19500);
    QVERIFY(BootstrapPlanner::nextPassMs(0.999999) > 19499);
    QCOMPARE(BootstrapPlanner::nextPassMs(-1.0), qint64{10500});
    QCOMPARE(BootstrapPlanner::nextPassMs(2.0), qint64{19500});
}

QTEST_GUILESS_MAIN(TestBootstrapPlanner)
#include "bootstrapplanner_test.moc"
