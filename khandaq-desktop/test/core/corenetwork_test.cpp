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

#include <QHash>
#include <QHostAddress>
#include <QMutex>
#include <QMutexLocker>
#include <QPair>
#include <QStringList>
#include <QtTest/QtTest>

#include <memory>
#include <utility>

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
    void aProxyIsLoggedByItsKindAlone();

private:
    /**
     * A core on the node list that runs, after the first pass of its loop; on the routes given,
     * else on the system's.
     */
    ToxCorePtr startedCore(IBootstrapListGenerator& list,
                           NetworkLook::SourceToward routes = NetworkLook::SourceToward());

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
                                        NetworkLook::SourceToward routes)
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
    QVERIFY2(said.contains(qMakePair(QtWarningMsg,
                                     QStringLiteral("The address of the HTTP proxy is too long"))),
             qPrintable(all));
    // What toxcore is given stays as it was.
    QCOMPARE(tox_options_get_proxy_type(*socks), TOX_PROXY_TYPE_SOCKS5);
    QCOMPARE(tox_options_get_proxy_type(*tooLong), TOX_PROXY_TYPE_NONE);
}

QTEST_GUILESS_MAIN(TestCoreNetwork)
#include "corenetwork_test.moc"
