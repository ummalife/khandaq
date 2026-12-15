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

#include "mock/mockbootstraplistgenerator.h"
#include "mock/mockcoresettings.h"
#include "src/core/core.h"
#include "src/core/networkdiagnostics.h"
#include "src/core/restrictednetworkmode.h"
#include "src/core/toxoptions.h"

#include <QDateTime>
#include <QHash>
#include <QHostAddress>
#include <QMutex>
#include <QMutexLocker>
#include <QPair>
#include <QSignalSpy>
#include <QStringList>
#include <QTcpServer>
#include <QtEndian>
#include <QtTest/QtTest>

#include <algorithm>
#include <memory>
#include <utility>
#include <vector>

namespace {
constexpr int passTimeoutMs = 10000;

/** A mark in the event log: what comes after it is of the test that set it. */
QString markLog()
{
    static int marks = 0;
    const QString mark = QStringLiteral("mark=%1").arg(++marks);
    NetworkDiagnostics::logEvent(QStringLiteral("test"), mark);
    return mark;
}

/** Whether an event of the kind, with the words, came after the mark. */
bool loggedAfter(const QString& mark, const QString& event, const QString& words)
{
    const QStringList lines = NetworkDiagnostics::eventLogSnapshot().split(QLatin1Char('\n'));
    bool after = false;
    for (const QString& line : lines) {
        if (!after) {
            after = line.endsWith(QStringLiteral("[test] ") + mark);
        } else if (line.contains(QLatin1Char('[') + event + QStringLiteral("] "))
                   && line.contains(words)) {
            return true;
        }
    }
    return false;
}

/** How many events of the kind, with the words, came after the mark. */
int timesLoggedAfter(const QString& mark, const QString& event, const QString& words)
{
    const QStringList lines = NetworkDiagnostics::eventLogSnapshot().split(QLatin1Char('\n'));
    bool after = false;
    int times = 0;
    for (const QString& line : lines) {
        if (!after) {
            after = line.endsWith(QStringLiteral("[test] ") + mark);
        } else if (line.contains(QLatin1Char('[') + event + QStringLiteral("] "))
                   && line.contains(words)) {
            ++times;
        }
    }
    return times;
}

/**
 * KHANDAQ (30.11.2026, C2): whether events came after the mark in the order given, each of its kind
 * and with its words.
 */
bool loggedInTurn(const QString& mark, const QList<QPair<QString, QString>>& events)
{
    const QStringList lines = NetworkDiagnostics::eventLogSnapshot().split(QLatin1Char('\n'));
    bool after = false;
    int next = 0;
    for (const QString& line : lines) {
        if (!after) {
            after = line.endsWith(QStringLiteral("[test] ") + mark);
        } else if (next < events.size()
                   && line.contains(QLatin1Char('[') + events[next].first + QStringLiteral("] "))
                   && line.contains(events[next].second)) {
            ++next;
        }
    }
    return next == events.size();
}

/**
 * KHANDAQ (30.11.2026, C2): toxcore's calls on the relays that stall, as a test makes them
 * (Core::setRelayStalls). Each is logged, and every drop names these keys, of relays that keep
 * stalling.
 */
Core::RelayStalls stallsDropping(const std::vector<ToxPk>& stalling)
{
    Core::RelayStalls stalls;
    stalls.drop = [stalling](Tox*, uint8_t* keys, uint32_t maxKeys) -> uint32_t {
        NetworkDiagnostics::logEvent(QStringLiteral("test_stalls"), QStringLiteral("drop"));
        const uint32_t count = static_cast<uint32_t>(stalling.size());
        for (uint32_t i = 0; i < std::min(count, maxKeys); ++i) {
            std::copy_n(stalling[i].getData(), ToxPk::size,
                        keys + static_cast<size_t>(i) * ToxPk::size);
        }
        return count;
    };
    stalls.forget = [](Tox*) {
        NetworkDiagnostics::logEvent(QStringLiteral("test_stalls"), QStringLiteral("forget"));
    };
    return stalls;
}

/** KHANDAQ (29.11.2026): the last pass that ran for the reason, of those the diagnostics keep. */
NetworkDiagnostics::PassRecord lastPass(const QString& reason)
{
    const std::vector<NetworkDiagnostics::PassRecord> passes = NetworkDiagnostics::recentPasses();
    for (auto it = passes.rbegin(); it != passes.rend(); ++it) {
        if (it->reason == reason) {
            return *it;
        }
    }
    return NetworkDiagnostics::PassRecord();
}

/** A node of the list on a loopback address: no pass reaches beyond the computer. */
DhtServer listed(int key, DhtServer::Tier tier, const QString& ipv4)
{
    DhtServer node;
    node.ipv4 = ipv4;
    node.publicKey = ToxPk(QString::number(key, 16).rightJustified(64, QLatin1Char('0')));
    node.statusUdp = true;
    node.statusTcp = true;
    node.udpPort = 9;
    node.tcpPorts = {9};
    node.tier = tier;
    return node;
}

/**
 * KHANDAQ (NET-02): a save of a profile that was online before: toxcore's own save with a TCP relay kept in it, on
 * this computer at the port given, which toxcore connects to at the first turn of its loop (do_messenger). Made by a
 * toxcore without UDP and without the local network, which sends nothing.
 */
QByteArray saveWithRelay(quint16 port)
{
    Tox_Options* const options = tox_options_new(nullptr);
    tox_options_set_udp_enabled(options, false);
    tox_options_set_local_discovery_enabled(options, false);
    tox_options_set_hole_punching_enabled(options, false);
    Tox* const tox = tox_new(options, nullptr);
    tox_options_free(options);
    if (!tox) {
        return QByteArray();
    }
    QByteArray save(static_cast<int>(tox_get_savedata_size(tox)), '\0');
    tox_get_savedata(tox, reinterpret_cast<uint8_t*>(save.data()));
    tox_kill(tox);
    // The section that ends the save: length 0, type 255 (STATE_TYPE_END), cookie 0x01ce, little endian. toxcore
    // reads up to it; what follows is padding.
    const int end = save.lastIndexOf(QByteArray::fromHex("00000000ff00ce01"));
    if (end < 0) {
        return QByteArray();
    }
    // One packed node (DHT.c pack_ip_port): TOX_TCP_INET, 127.0.0.1, the port in network order, a key.
    QByteArray node = QByteArray::fromHex("827f000001");
    node.append(static_cast<char>(port >> 8)).append(static_cast<char>(port & 0xff));
    node.append(QByteArray(TOX_PUBLIC_KEY_SIZE, '\x5a'));
    // Its section: the length, type 10 (STATE_TYPE_TCP_RELAY), cookie 0x01ce.
    QByteArray section(4, '\0');
    qToLittleEndian<quint32>(static_cast<quint32>(node.size()), section.data());
    section.append(QByteArray::fromHex("0a00ce01")).append(node);
    save.insert(end, section);
    return save;
}

/** KHANDAQ (NET-02): settings that ask for UDP and the local network: only made into options, never a core. */
class LanSettings : public MockSettings
{
public:
    bool getEnableLanDiscovery() const override
    {
        return true;
    }
};

/**
 * KHANDAQ (29.11.2026): the routes of a system as a test sets them, the source of each host, which
 * a core asks of on its thread (Core::setRoutes), and the hosts it asked toward.
 */
class Routes
{
public:
    void route(const QString& host, const QString& source)
    {
        const QMutexLocker locker(&mutex);
        sources.insert(host, source);
    }

    QStringList asked() const
    {
        const QMutexLocker locker(&mutex);
        return askedHosts;
    }

    NetworkLook::SourceToward sourceToward()
    {
        return [this](const QHostAddress& host) {
            const QMutexLocker locker(&mutex);
            askedHosts << host.toString();
            return QHostAddress(sources.value(host.toString()));
        };
    }

private:
    mutable QMutex mutex;
    QHash<QString, QString> sources;
    QStringList askedHosts;
};
} // namespace

/**
 * KHANDAQ (28.11.2026, review of desktop wave 1): what a running core does when the system tells
 * of its network, and what it logs of a proxy. The node lists hold loopback addresses alone, so
 * no pass reaches beyond the computer, and the routes of the system toward them name no network on
 * any machine (NetworkLook); a test that needs a network gives the core routes of its own.
 */
class TestCoreNetwork : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void aChangeOnTheSameNetworkAsksAPassWithoutStartingOver();
    void aSplitTunnelComingUpIsAnotherNetwork();
    void theNetworkIsLookedAtTowardTheListAsItComes();
    void connectAgainRightAfterAChangeOfNetworkStillAsks();
    void aWakeStartsOverAsOnANewNetwork();
    void aWakeLooksTheNamesOfTheListUpAgain();
    void aWakeGivesWayToAChangeOfNetworkInItsTwoSeconds();
    void signsWithinAMinuteOfAWakeAreThatWake();
    void anOfflinePassDropsTheRelaysThatStallFirst();
    void startingOverForgetsTheStallsOfTheRelays();
    void aWakeForgetsTheStallsOfTheRelays();
    void aProxyIsLoggedByItsKindAlone();
    void aDebugBuildTakesTheUdpPortsOfAWalk();
    void aProxyThatCannotBeUsedHoldsTheNetwork_data();
    void aProxyThatCannotBeUsedHoldsTheNetwork();
    void aHeldCoreSendsNothing();
    void withoutAProxyTheSameProfileReachesTheRelay();
    void aGroupLeftWhileHeldIsLeftByTheNextStart();

private:
    /**
     * A core on the node list that runs, after the first pass of its loop; on the routes given,
     * else on the system's; with the calls on the relays that stall given (KHANDAQ, 30.11.2026,
     * C2), else toxcore's.
     */
    ToxCorePtr startedCore(IBootstrapListGenerator& list,
                           NetworkLook::SourceToward routes = NetworkLook::SourceToward(),
                           Core::RelayStalls stalls = Core::RelayStalls());

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

void TestCoreNetwork::initTestCase()
{
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
    nodes.setBootstrapNodes({listed(1, DhtServer::Tier::Other, QStringLiteral("127.0.0.1"))});
}

ToxCorePtr TestCoreNetwork::startedCore(IBootstrapListGenerator& list,
                                        NetworkLook::SourceToward routes, Core::RelayStalls stalls)
{
    const QString mark = markLog();
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    ToxCorePtr core = Core::makeToxCore(QByteArray(), settings, list, &error);
    if (!core) {
        return core;
    }
    if (routes) {
        core->setRoutes(std::move(routes));
    }
    if (stalls.drop) {
        core->setRelayStalls(std::move(stalls));
    }
    core->start();
    if (!QTest::qWaitFor(
            [&mark]() {
                return loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                   QStringLiteral(" reason=start "));
            },
            passTimeoutMs)) {
        core.reset();
    }
    return core;
}

void TestCoreNetwork::aChangeOnTheSameNetworkAsksAPassWithoutStartingOver()
{
    // KHANDAQ (liveness rule 13): Qt tells of every configuration that changes, of a virtual
    // machine or a VPN of other routes too. On the same network that asks a pass as the passes
    // are: it starts nothing over. KHANDAQ (29.11.2026): on routes that name a network, which
    // stays the one it was.
    Routes routes;
    routes.route(QStringLiteral("127.0.0.1"), QStringLiteral("192.168.1.20"));
    const ToxCorePtr core = startedCore(nodes, routes.sourceToward());
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_config ")),
                             passTimeoutMs);
    // Nothing started over: no other network was told, and no pass ran for one but for the system
    // coming online, which Qt itself may tell of meanwhile (onOnlineStateChanged).
    QVERIFY(!loggedAfter(mark, QStringLiteral("network_changed"),
                         QStringLiteral("another network")));
    QVERIFY(loggedAfter(mark, QStringLiteral("network_changed"), QStringLiteral("online"))
            || !loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                            QStringLiteral(" reason=network_change ")));
    QVERIFY(routes.asked().contains(QStringLiteral("127.0.0.1")));
}

void TestCoreNetwork::aSplitTunnelComingUpIsAnotherNetwork()
{
    // KHANDAQ (29.11.2026): a VPN that leaves the addresses of Russia out of its tunnel, as split
    // tunnels there do, changes the routes toward the other tiers alone: another network, and the
    // passes start over.
    MockBootstrapListGenerator tiers;
    tiers.setBootstrapNodes({listed(2, DhtServer::Tier::Ru, QStringLiteral("127.0.0.2")),
                             listed(3, DhtServer::Tier::Other, QStringLiteral("127.0.0.3")),
                             listed(4, DhtServer::Tier::Hosting, QStringLiteral("127.0.0.4"))});
    Routes routes;
    routes.route(QStringLiteral("127.0.0.2"), QStringLiteral("192.168.1.20"));
    routes.route(QStringLiteral("127.0.0.3"), QStringLiteral("192.168.1.20"));
    routes.route(QStringLiteral("127.0.0.4"), QStringLiteral("192.168.1.20"));
    const ToxCorePtr core = startedCore(tiers, routes.sourceToward());
    if (!core) {
        QFAIL("The core did not start");
    }
    // A look on the network as it is, which the next is compared with.
    const QString before = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(before, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_config ")),
                             passTimeoutMs);
    QVERIFY(!loggedAfter(before, QStringLiteral("network_changed"),
                         QStringLiteral("another network")));

    // The tunnel comes up: the ru node goes the way it went. A look of the loop may see it first.
    const QString up = markLog();
    routes.route(QStringLiteral("127.0.0.3"), QStringLiteral("10.8.0.2"));
    routes.route(QStringLiteral("127.0.0.4"), QStringLiteral("10.8.0.2"));
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(up, QStringLiteral("network_changed"),
                                         QStringLiteral("another network")),
                             passTimeoutMs);
}

void TestCoreNetwork::theNetworkIsLookedAtTowardTheListAsItComes()
{
    // KHANDAQ (29.11.2026, rule 8): a name of the list is not asked toward, though it was looked
    // up: a change of network forgets what it stands for, and the look would go toward another
    // node until a lookup found it again, another network each time. The lookup runs off the
    // thread of the core (QHostInfo::fromName), and its end comes back to it.
    MockBootstrapListGenerator named;
    named.setBootstrapNodes({listed(5, DhtServer::Tier::Ru, QStringLiteral("localhost")),
                             listed(6, DhtServer::Tier::Ru, QStringLiteral("127.0.0.6"))});
    Routes routes;
    routes.route(QStringLiteral("127.0.0.6"), QStringLiteral("192.168.1.20"));
    // Asked toward, what the name stands for would be a network of its own.
    routes.route(QStringLiteral("127.0.0.1"), QStringLiteral("192.168.1.30"));
    routes.route(QStringLiteral("::1"), QStringLiteral("2001:db8:aaaa:1::30"));
    const QString started = markLog();
    const ToxCorePtr core = startedCore(named, routes.sourceToward());
    if (!core) {
        QFAIL("The core did not start");
    }
    // The name was found, and a pass took what it stands for.
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(started, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=resolved ")),
                             passTimeoutMs);
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_config ")),
                             passTimeoutMs);
    const QStringList asked = routes.asked();
    const QString toward = asked.join(QLatin1Char(' '));
    QVERIFY2(asked.contains(QStringLiteral("127.0.0.6")), qPrintable(toward));
    QVERIFY2(!asked.contains(QStringLiteral("127.0.0.1")), qPrintable(toward));
    QVERIFY2(!asked.contains(QStringLiteral("::1")), qPrintable(toward));
    QVERIFY(!loggedAfter(started, QStringLiteral("network_changed"),
                         QStringLiteral("another network")));
}

void TestCoreNetwork::connectAgainRightAfterAChangeOfNetworkStillAsks()
{
    // KHANDAQ (liveness rule 13): the person's Connect again has a clock of its own: a change of
    // network a moment before, which ran a pass of its own, holds it back no more.
    const ToxCorePtr core = startedCore(nodes);
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onOnlineStateChanged", Qt::QueuedConnection,
                                      Q_ARG(bool, true)));
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::reconnect, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=manual ")),
                             passTimeoutMs);
    // Coming online is another network.
    QVERIFY(loggedAfter(mark, QStringLiteral("network_changed"), QStringLiteral("online")));
}

void TestCoreNetwork::aWakeStartsOverAsOnANewNetwork()
{
    // KHANDAQ (29.11.2026, C11, docs/NETWORK.md rule 21): Connect again starts the passes over on
    // the same network, so a wake of the phones would not start them over again for 5 minutes,
    // and the relay of the first pass stays on its way. The system's word that the computer woke
    // starts them over all the same, 2 s later and as on a new network: from pass 0, and that
    // relay, whose socket the sleep broke, out of the budget. It forgets the stalls of the relays
    // too (rule 19, aWakeForgetsTheStallsOfTheRelays).
    Routes routes;
    routes.route(QStringLiteral("127.0.0.1"), QStringLiteral("192.168.1.20"));
    const ToxCorePtr core = startedCore(nodes, routes.sourceToward());
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString manual = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::reconnect, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(manual, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=manual ")),
                             passTimeoutMs);
    QCOMPARE(lastPass(QStringLiteral("manual")).settling, 1);

    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(
        loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over"))
            || loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way")),
        passTimeoutMs);
    if (loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way"))) {
        // Qt told of the system coming online meanwhile, which started the passes over itself.
        QVERIFY(loggedAfter(mark, QStringLiteral("network_changed"), QStringLiteral("online")));
        QSKIP("The system came online during the wake, which gave way to it");
    }
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" n=0 reason=wake ")),
                             passTimeoutMs);
    QCOMPARE(lastPass(QStringLiteral("wake")).settling, 0);
    QVERIFY(loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over network=same")));
    QVERIFY(loggedAfter(mark, QStringLiteral("reconnect_attempt"), QStringLiteral("reason=wake")));
}

void TestCoreNetwork::aWakeLooksTheNamesOfTheListUpAgain()
{
    // KHANDAQ (29.11.2026, C11, rules 21 and 8): what a name of a user's list stood for was found
    // on the network before the sleep. A wake forgets it, as another network does, and the pass of
    // the wake has it looked up again, off the thread of the core; a pass then takes what it finds.
    MockBootstrapListGenerator named;
    named.setBootstrapNodes({listed(7, DhtServer::Tier::Ru, QStringLiteral("localhost")),
                             listed(8, DhtServer::Tier::Ru, QStringLiteral("127.0.0.8"))});
    const QString started = markLog();
    const ToxCorePtr core = startedCore(named);
    if (!core) {
        QFAIL("The core did not start");
    }
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(started, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=resolved ")),
                             passTimeoutMs);
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(
        loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over"))
            || loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way")),
        passTimeoutMs);
    // Forgotten by the wake, or by the change of network it gave way to.
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=resolved ")),
                             passTimeoutMs);
}

void TestCoreNetwork::aWakeGivesWayToAChangeOfNetworkInItsTwoSeconds()
{
    // KHANDAQ (29.11.2026, C11, rules 21 and 23): a laptop that wakes on another network tells of
    // both. A change of network after the first sign of the wake started the passes over as the
    // wake would: when its 2 s are up, the wake does not start them over a second time.
    const ToxCorePtr core = startedCore(nodes);
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onOnlineStateChanged", Qt::QueuedConnection,
                                      Q_ARG(bool, true)));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("wake"),
                                         QStringLiteral("gave_way to=network_change")),
                             passTimeoutMs);
    QVERIFY(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                        QStringLiteral(" reason=network_change ")));
    QVERIFY(!loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over")));
    QVERIFY(!loggedAfter(mark, QStringLiteral("bootstrap_pass"), QStringLiteral(" reason=wake ")));
}

void TestCoreNetwork::signsWithinAMinuteOfAWakeAreThatWake()
{
    // KHANDAQ (29.11.2026, C11, rule 23): Windows tells of a wake once for each window, and the
    // loop sees the gap of the sleep too. The first sign starts the wake 2 s later; a sign before
    // it, or within a minute after it, does nothing.
    const ToxCorePtr core = startedCore(nodes);
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    const qint64 signedMs = QDateTime::currentMSecsSinceEpoch();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(
        loggedAfter(mark, QStringLiteral("bootstrap_pass"), QStringLiteral(" reason=wake "))
            || loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way")),
        passTimeoutMs);
    const bool startedOver =
        loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over"));
    if (startedOver) {
        // The debounce of a change of network, give or take the timer's slack.
        const qint64 waitedMs = lastPass(QStringLiteral("wake")).wallMs - signedMs;
        QVERIFY2(waitedMs >= 1800, qPrintable(QString::number(waitedMs)));
    }

    const QString after = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(after, QStringLiteral("wake"),
                                         QStringLiteral("from=system same_wake")),
                             passTimeoutMs);
    // Past the time a wake of its own would have started.
    QTest::qWait(3000);
    QCOMPARE(timesLoggedAfter(mark, QStringLiteral("wake"), QStringLiteral(" starts_in_ms=")), 1);
    QCOMPARE(timesLoggedAfter(mark, QStringLiteral("wake"), QStringLiteral(" same_wake")), 2);
    QCOMPARE(timesLoggedAfter(mark, QStringLiteral("wake"), QStringLiteral("start_over"))
                 + timesLoggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way")),
             1);
    QCOMPARE(timesLoggedAfter(mark, QStringLiteral("bootstrap_pass"),
                              QStringLiteral(" reason=wake ")),
             startedOver ? 1 : 0);
}

void TestCoreNetwork::anOfflinePassDropsTheRelaysThatStallFirst()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rules 16 and 17): every pass of a node offline first
    // has toxcore drop the relays that keep stalling, and is planned after that. Here toxcore drops
    // the first relay of the list at every pass, and one it took from a friend: the first rests
    // and is not waited for, so the first pass adds the second alone; the friend's, which no pass
    // adds, does not count as resting. The log and "Copy diagnostics" name both by the first 8
    // digits of their keys.
    DhtServer stalling = listed(9, DhtServer::Tier::Ru, QStringLiteral("127.0.0.9"));
    stalling.publicKey = ToxPk(QStringLiteral("A1B2C3D4") + QString(56, QLatin1Char('0')));
    const ToxPk friends(QStringLiteral("E5F6A7B8") + QString(56, QLatin1Char('0')));
    MockBootstrapListGenerator list;
    list.setBootstrapNodes(
        {stalling, listed(10, DhtServer::Tier::Other, QStringLiteral("127.0.0.10"))});
    const QString started = markLog();
    const ToxCorePtr core = startedCore(list, NetworkLook::SourceToward(),
                                        stallsDropping({stalling.publicKey, friends}));
    if (!core) {
        QFAIL("The core did not start");
    }
    const NetworkDiagnostics::PassRecord start = lastPass(QStringLiteral("start"));
    QCOMPARE(start.dropped, 2);
    QCOMPARE(start.droppedKeys,
             (QStringList{QStringLiteral("A1B2C3D4"), QStringLiteral("E5F6A7B8")}));
    QCOMPARE(start.resting, 1);
    QCOMPARE(start.relaysAdded, 1);
    QVERIFY(loggedInTurn(started, {{QStringLiteral("test_stalls"), QStringLiteral("drop")},
                                   {QStringLiteral("bootstrap_pass"),
                                    QStringLiteral(" reason=start ")}}));
    QVERIFY(loggedAfter(started, QStringLiteral("bootstrap_pass"),
                        QStringLiteral(" dropped=2 dropped_keys=A1B2C3D4,E5F6A7B8")));

    // Connect again starts over, which ends every rest. The drop of its pass comes after that, so
    // the first rests again, and the pass waits for the second, still on its way.
    const QString manual = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::reconnect, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(manual, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=manual ")),
                             passTimeoutMs);
    if (loggedAfter(started, QStringLiteral("network_changed"), QString())) {
        QSKIP("The system told of another network meanwhile, which started the passes over");
    }
    const NetworkDiagnostics::PassRecord again = lastPass(QStringLiteral("manual"));
    QCOMPARE(again.dropped, 2);
    QCOMPARE(again.resting, 1);
    QCOMPARE(again.settling, 1);
    QCOMPARE(again.relaysAdded, 0);
}

void TestCoreNetwork::startingOverForgetsTheStallsOfTheRelays()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 19): Connect again and another network start
    // the passes over, and toxcore forgets the stalls of the relays before the pass that comes
    // with them. A change of the configuration on the same network starts nothing over and
    // forgets nothing.
    Routes routes;
    routes.route(QStringLiteral("127.0.0.1"), QStringLiteral("192.168.1.20"));
    const ToxCorePtr core = startedCore(nodes, routes.sourceToward(), stallsDropping({}));
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString manual = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::reconnect, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(manual, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=manual ")),
                             passTimeoutMs);
    QVERIFY(loggedInTurn(manual, {{QStringLiteral("test_stalls"), QStringLiteral("forget")},
                                  {QStringLiteral("reconnect_manual"), QString()},
                                  {QStringLiteral("bootstrap_pass"),
                                   QStringLiteral(" reason=manual ")}}));

    const QString another = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onOnlineStateChanged", Qt::QueuedConnection,
                                      Q_ARG(bool, true)));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(another, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_change ")),
                             passTimeoutMs);
    QVERIFY(loggedInTurn(another, {{QStringLiteral("network_changed"), QStringLiteral("online")},
                                   {QStringLiteral("test_stalls"), QStringLiteral("forget")},
                                   {QStringLiteral("bootstrap_pass"),
                                    QStringLiteral(" reason=network_change ")}}));

    const QString same = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(same, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_config ")),
                             passTimeoutMs);
    // Unless Qt told of another network meanwhile.
    QVERIFY(!loggedAfter(same, QStringLiteral("test_stalls"), QStringLiteral("forget"))
            || loggedAfter(same, QStringLiteral("network_changed"), QString()));
}

void TestCoreNetwork::aWakeForgetsTheStallsOfTheRelays()
{
    // KHANDAQ (30.11.2026, C2, docs/NETWORK.md rules 19 and 21): a sleep broke every socket at
    // once, which says nothing of any relay. The wake starts the passes over as another network
    // does, and toxcore forgets the stalls of the relays before the pass of the wake.
    const ToxCorePtr core = startedCore(nodes, NetworkLook::SourceToward(), stallsDropping({}));
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(
        loggedAfter(mark, QStringLiteral("bootstrap_pass"), QStringLiteral(" reason=wake "))
            || loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way")),
        passTimeoutMs);
    if (loggedAfter(mark, QStringLiteral("wake"), QStringLiteral("gave_way"))) {
        // Qt told of the system coming online meanwhile, which started over and forgot itself.
        QVERIFY(loggedInTurn(mark, {{QStringLiteral("network_changed"), QString()},
                                    {QStringLiteral("test_stalls"), QStringLiteral("forget")}}));
        QSKIP("The system came online during the wake, which gave way to it");
    }
    QVERIFY(loggedInTurn(mark, {{QStringLiteral("wake"), QStringLiteral("start_over")},
                                {QStringLiteral("test_stalls"), QStringLiteral("forget")},
                                {QStringLiteral("bootstrap_pass"),
                                 QStringLiteral(" reason=wake ")}}));
}

void TestCoreNetwork::aProxyIsLoggedByItsKindAlone()
{
    // KHANDAQ (review of desktop wave 1): the log may go to support; the address of a proxy, the
    // person's own server perhaps, never does. KHANDAQ (29.11.2026): the lines are taken where
    // makeToxOptions says them, whatever QT_LOGGING_RULES would let through.
    MockSettings proxied;
    proxied.setProxyType(MockSettings::ProxyType::ptSOCKS5);
    proxied.setProxyAddr(QStringLiteral("203.0.113.7"));
    proxied.setProxyPort(1080);
    QList<QPair<QtMsgType, QString>> said;
    const ToxOptions::Log take = [&said](QtMsgType type, const QString& line) {
        said.append(qMakePair(type, line));
    };
    const std::unique_ptr<ToxOptions> socks =
        ToxOptions::makeToxOptions(QByteArray(), proxied, take);
    proxied.setProxyType(MockSettings::ProxyType::ptHTTP);
    proxied.setProxyAddr(QStringLiteral("203.0.113.7.") + QString(300, QLatin1Char('a')));
    const std::unique_ptr<ToxOptions> tooLong =
        ToxOptions::makeToxOptions(QByteArray(), proxied, take);
    QVERIFY(socks);
    QVERIFY(tooLong);
    QStringList lines;
    for (const QPair<QtMsgType, QString>& line : said) {
        lines << line.second;
    }
    const QString all = lines.join(QLatin1Char('\n'));
    QVERIFY2(!all.contains(QStringLiteral("203.0.113.7")), qPrintable(all));
    // The proxy that goes is told of in passing, the one that cannot as a warning.
    QVERIFY2(said.contains(qMakePair(QtDebugMsg, QStringLiteral("Using a SOCKS5 proxy"))),
             qPrintable(all));
    QVERIFY2(said.contains(qMakePair(
                 QtWarningMsg, QStringLiteral("network held: the HTTP proxy cannot be used (address)"))),
             qPrintable(all));
    // What toxcore is given stays as it was.
    QCOMPARE(tox_options_get_proxy_type(*socks), TOX_PROXY_TYPE_SOCKS5);
    QCOMPARE(tox_options_get_proxy_type(*tooLong), TOX_PROXY_TYPE_NONE);
}

/**
 * KHANDAQ (hand passes, 15.12.2026): a walk's instance takes UDP ports of its own, out of toxcore's
 * 33445-33545 where a person's own client on the same computer may listen; only a Debug build reads them.
 */
void TestCoreNetwork::aDebugBuildTakesTheUdpPortsOfAWalk()
{
    using Ports = std::pair<quint16, quint16>;
    QCOMPARE(ToxOptions::qaUdpPorts(QStringLiteral("33550-33649")), Ports(33550, 33649));
    QCOMPARE(ToxOptions::qaUdpPorts(QStringLiteral("33600")), Ports(33600, 33600));
    for (const QString& bad :
         {QString(), QStringLiteral("x"), QStringLiteral("0"), QStringLiteral("33649-33550"),
          QStringLiteral("33550-70000"), QStringLiteral("33550-"), QStringLiteral("1-2-3")}) {
        QCOMPARE(ToxOptions::qaUdpPorts(bad), Ports(0, 0));
    }
    MockSettings plain;
    plain.setProxyType(MockSettings::ProxyType::ptNone);
    qputenv(toxQaUdpPortsVariable, "33560-33649");
    const std::unique_ptr<ToxOptions> walk = ToxOptions::makeToxOptions(QByteArray(), plain);
    qunsetenv(toxQaUdpPortsVariable);
    const std::unique_ptr<ToxOptions> person = ToxOptions::makeToxOptions(QByteArray(), plain);
    QVERIFY(walk);
    QVERIFY(person);
#ifndef NDEBUG
    QCOMPARE(tox_options_get_start_port(*walk), quint16(33560));
    QCOMPARE(tox_options_get_end_port(*walk), quint16(33649));
#else
    QCOMPARE(tox_options_get_start_port(*walk), quint16(0));
    QCOMPARE(tox_options_get_end_port(*walk), quint16(0));
#endif
    // Without the variable, toxcore's own range, as in every Release build.
    QCOMPARE(tox_options_get_start_port(*person), quint16(0));
    QCOMPARE(tox_options_get_end_port(*person), quint16(0));
}

void TestCoreNetwork::aProxyThatCannotBeUsedHoldsTheNetwork_data()
{
    QTest::addColumn<int>("type");
    QTest::addColumn<QString>("address");
    QTest::addColumn<int>("port");
    QTest::addColumn<int>("fault");
    const int socks = static_cast<int>(MockSettings::ProxyType::ptSOCKS5);
    const int http = static_cast<int>(MockSettings::ProxyType::ptHTTP);
    const int none = static_cast<int>(ToxOptions::ProxyFault::None);
    const int address = static_cast<int>(ToxOptions::ProxyFault::Address);
    const int port = static_cast<int>(ToxOptions::ProxyFault::Port);
    // docs/NETWORK.md rule 47, the desktop's column: it passes names to toxcore.
    QTest::newRow("switched on, no address yet") << socks << QString() << 1080 << address;
    QTest::newRow("spaces") << http << QStringLiteral("   ") << 8080 << address;
    QTest::newRow("port 0") << socks << QStringLiteral("203.0.113.7") << 0 << port;
    QTest::newRow("neither: the address first") << socks << QString() << 0 << address;
    QTest::newRow("255 bytes") << socks << QString(255, QLatin1Char('a')) << 1080 << none;
    QTest::newRow("256 bytes") << socks << QString(256, QLatin1Char('a')) << 1080 << address;
    QTest::newRow("256 bytes of 128 letters") << socks << QString(128, QChar(0x0436)) << 1080 << address;
    QTest::newRow("0.0.0.0") << socks << QStringLiteral("0.0.0.0") << 1080 << address;
    QTest::newRow("::") << socks << QStringLiteral("::") << 1080 << address;
    QTest::newRow("[::]") << http << QStringLiteral("[::]") << 1080 << address;
    QTest::newRow("multicast v4") << socks << QStringLiteral("224.0.0.1") << 1080 << address;
    QTest::newRow("multicast v6") << socks << QStringLiteral("ff02::1") << 1080 << address;
    QTest::newRow("a literal") << socks << QStringLiteral("127.0.0.1") << 1080 << none;
    QTest::newRow("a name") << http << QStringLiteral("proxy.example") << 3128 << none;
    QTest::newRow("IPv6") << socks << QStringLiteral("2001:db8::7") << 1 << none;
}

void TestCoreNetwork::aProxyThatCannotBeUsedHoldsTheNetwork()
{
    // KHANDAQ (NET-02, docs/NETWORK.md rules 47, 48 and 51): a proxy switched on that cannot be used holds the
    // network: no proxy, no UDP, no LAN discovery, no hole punching for toxcore, whatever the settings ask; it went
    // direct, UDP as set. One line of the log names the type and the field, never the address or the port.
    QFETCH(int, type);
    QFETCH(QString, address);
    QFETCH(int, port);
    QFETCH(int, fault);
    const auto expected = static_cast<ToxOptions::ProxyFault>(fault);
    QCOMPARE(ToxOptions::proxyFault(address, static_cast<quint16>(port)), expected);
    LanSettings asked;
    asked.setProxyType(static_cast<MockSettings::ProxyType>(type));
    asked.setProxyAddr(address);
    asked.setProxyPort(static_cast<quint16>(port));
    QList<QPair<QtMsgType, QString>> said;
    const ToxOptions::Log take = [&said](QtMsgType kind, const QString& line) {
        said.append(qMakePair(kind, line));
    };
    const std::unique_ptr<ToxOptions> options = ToxOptions::makeToxOptions(QByteArray(), asked, take);
    QVERIFY(options);
    QCOMPARE(options->heldFor(), expected);
    // Through a proxy or held, never UDP, nor hole punching, which is UDP's.
    QVERIFY(!tox_options_get_udp_enabled(*options));
    QVERIFY(!tox_options_get_hole_punching_enabled(*options));
    const QString kind = type == static_cast<int>(MockSettings::ProxyType::ptHTTP) ? QStringLiteral("HTTP")
                                                                                 : QStringLiteral("SOCKS5");
    QStringList lines;
    for (const QPair<QtMsgType, QString>& line : said) {
        lines << line.second;
    }
    const QString all = lines.join(QLatin1Char('\n'));
    if (expected == ToxOptions::ProxyFault::None) {
        QVERIFY(tox_options_get_proxy_type(*options) != TOX_PROXY_TYPE_NONE);
        QCOMPARE(tox_options_get_proxy_port(*options), static_cast<uint16_t>(port));
        QVERIFY2(!all.contains(QStringLiteral("network held")), qPrintable(all));
        return;
    }
    QCOMPARE(tox_options_get_proxy_type(*options), TOX_PROXY_TYPE_NONE);
    QVERIFY(!tox_options_get_local_discovery_enabled(*options));
    const QString line = QStringLiteral("network held: the %1 proxy cannot be used (%2)")
                             .arg(kind, ToxOptions::faultName(expected));
    QCOMPARE(said.count(qMakePair(QtWarningMsg, line)), 1);
    if (!address.trimmed().isEmpty()) {
        QVERIFY2(!all.contains(address.trimmed()), qPrintable(all));
    }
    QVERIFY2(!all.contains(QStringLiteral("1080")), qPrintable(all));
}

void TestCoreNetwork::aHeldCoreSendsNothing()
{
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): the core is made, but holds its network: toxcore binds no UDP port,
    // its loop does not run (its first turn connects to the relays of the save), no pass runs, the routes of the
    // system are not looked at (a socket toward the nodes), whatever asks: Reconnect, a wake, a change of network.
    // A relay of the save and of the list listens on this computer; the core started with the proxy switched on and
    // no address must never reach it. Before, it connected to it directly.
    QTcpServer relay;
    QVERIFY(relay.listen(QHostAddress::LocalHost));
    int reached = 0;
    connect(&relay, &QTcpServer::newConnection, this, [&relay, &reached] {
        while (QTcpSocket* const socket = relay.nextPendingConnection()) {
            ++reached;
            socket->abort();
            socket->deleteLater();
        }
    });
    const QByteArray save = saveWithRelay(relay.serverPort());
    QVERIFY(!save.isEmpty());
    DhtServer node = listed(7, DhtServer::Tier::Ru, QStringLiteral("127.0.0.1"));
    node.udpPort = relay.serverPort();
    node.tcpPorts = {relay.serverPort()};
    MockBootstrapListGenerator list;
    list.setBootstrapNodes({node});
    MockSettings held;
    held.setProxyType(MockSettings::ProxyType::ptSOCKS5);
    held.setProxyAddr(QString());
    held.setProxyPort(1080);
    Routes routes;
    const QString mark = markLog();
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    ToxCorePtr core = Core::makeToxCore(save, held, list, &error);
    QVERIFY(core);
    QCOMPARE(core->networkHeldFor(), ToxOptions::ProxyFault::Address);
    core->setRoutes(routes.sourceToward());
    QSignalSpy link(core.get(), &Core::selfLinkChanged);
    core->start();
    // The state of the node is said, offline.
    QTRY_COMPARE_WITH_TIMEOUT(link.count(), 1, passTimeoutMs);
    QCOMPARE(link.at(0).at(0).toInt(), static_cast<int>(TOX_CONNECTION_NONE));
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::reconnect, Qt::QueuedConnection));
    QVERIFY(QMetaObject::invokeMethod(core.get(), &Core::systemWoke, Qt::QueuedConnection));
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged", Qt::QueuedConnection));
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onOnlineStateChanged", Qt::QueuedConnection,
                                      Q_ARG(bool, true)));
    // Longer than a wake waits (2 s) and than toxcore's first turns would take to connect.
    QTest::qWait(4000);
    QCOMPARE(reached, 0);
    QVERIFY(!loggedAfter(mark, QStringLiteral("bootstrap_pass"), QString()));
    QVERIFY(!loggedAfter(mark, QStringLiteral("bootstrap_dht"), QString()));
    QVERIFY(routes.asked().isEmpty());
    Tox_Err_Get_Port portError;
    tox_self_get_udp_port(core->getTox(), &portError);
    QCOMPARE(portError, TOX_ERR_GET_PORT_NOT_BOUND);
    // "Copy diagnostics" names the type set and the field.
    QCOMPARE(core->networkDiagnostics().proxy, QStringLiteral("socks5 held=address"));
    QCOMPARE(link.count(), 1);
    core->stop();
    QCOMPARE(reached, 0);
}

void TestCoreNetwork::withoutAProxyTheSameProfileReachesTheRelay()
{
    // KHANDAQ (NET-02): what aHeldCoreSendsNothing watches for can be seen: the same save without a proxy connects
    // to the relay of this computer, with no node list at all: toxcore's loop dials the relays of the save.
    QTcpServer relay;
    QVERIFY(relay.listen(QHostAddress::LocalHost));
    int reached = 0;
    connect(&relay, &QTcpServer::newConnection, this, [&relay, &reached] {
        while (QTcpSocket* const socket = relay.nextPendingConnection()) {
            ++reached;
            socket->abort();
            socket->deleteLater();
        }
    });
    const QByteArray save = saveWithRelay(relay.serverPort());
    QVERIFY(!save.isEmpty());
    MockBootstrapListGenerator noNodes;
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    ToxCorePtr core = Core::makeToxCore(save, settings, noNodes, &error);
    QVERIFY(core);
    QCOMPARE(core->networkHeldFor(), ToxOptions::ProxyFault::None);
    core->start();
    QTRY_VERIFY_WITH_TIMEOUT(reached > 0, passTimeoutMs);
    core->stop();
}

void TestCoreNetwork::aGroupLeftWhileHeldIsLeftByTheNextStart()
{
    // KHANDAQ (NET-02, docs/NETWORK.md rule 48): held, toxcore's loop never runs, not even for the leaves that wait
    // when the profile closes (leavePendingGroupsNow): its first turn would connect to the relays of the save. A
    // group left then stays in the save, so the profile keeps its chat id, and the next start whose network runs
    // finishes the leave.
    QTcpServer relay;
    QVERIFY(relay.listen(QHostAddress::LocalHost));
    const QByteArray save = saveWithRelay(relay.serverPort());
    QVERIFY(!save.isEmpty());
    MockSettings held;
    held.setProxyType(MockSettings::ProxyType::ptHTTP);
    held.setProxyAddr(QStringLiteral("203.0.113.7"));
    held.setProxyPort(0);
    MockBootstrapListGenerator noNodes;
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    ToxCorePtr core = Core::makeToxCore(save, held, noNodes, &error);
    QVERIFY(core);
    QCOMPARE(core->networkHeldFor(), ToxOptions::ProxyFault::Port);
    const int group = core->createGroup(QStringLiteral("Held"), TOX_GROUP_PRIVACY_STATE_PRIVATE);
    QVERIFY(group >= 0);
    QSignalSpy kept(core.get(), &Core::pendingGroupLeavesChanged);
    QSignalSpy saved(core.get(), &Core::saveRequest);
    core->removeGroup(group);
    core->leavePendingGroupsNow();
    // toxcore kept the group: its loop did not turn, and nothing reached the relay.
    QCOMPARE(tox_group_get_number_groups(core->getTox()), 1u);
    QCOMPARE(saved.count(), 0);
    QVERIFY(!relay.waitForNewConnection(1500));
    QVERIFY(kept.count() >= 1);
    const QString stored = kept.last().at(0).toString();
    QVERIFY(!stored.isEmpty());
    QCOMPARE(core->getPendingGroupLeaves(), stored);
    const QByteArray heldSave = core->getToxSaveData();
    core.reset();

    // The next start, the proxy put right (here: off): the leave is finished, and the group goes.
    ToxCorePtr next = Core::makeToxCore(heldSave, settings, noNodes, &error);
    QVERIFY(next);
    QCOMPARE(tox_group_get_number_groups(next->getTox()), 1u);
    next->leaveStoredGroups(stored);
    next->leavePendingGroupsNow();
    QCOMPARE(tox_group_get_number_groups(next->getTox()), 0u);
}

QTEST_GUILESS_MAIN(TestCoreNetwork)
#include "corenetwork_test.moc"
