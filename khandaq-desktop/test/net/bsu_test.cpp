/*
    Copyright © 2018-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/net/bootstrapnodeupdater.h"
#include "src/core/bootstrapplanner.h"
#include "src/persistence/paths.h"

#include <QNetworkProxy>
#include <QSignalSpy>
#include <QTemporaryDir>

#include <QtTest/QtTest>

// Needed to make this type known to Qt
Q_DECLARE_METATYPE(QList<DhtServer>)

class TestBootstrapNodesUpdater : public QObject
{
    Q_OBJECT
public:
    TestBootstrapNodesUpdater();
private slots:
    // KHANDAQ (audit A44): the online test exercised the removed unpinned nodes.tox.chat fetch.
    void testLocal();
    void theShippedListCarriesTiersAndTheFastSet();
    void theFirstPassOfTheShippedListIsItsFastSet();
    void aUserListWithoutTheNewFieldsStillLoads();

private:
    static const DhtServer* byIpv4(const QList<DhtServer>& nodes, const QString& ipv4);
};

TestBootstrapNodesUpdater::TestBootstrapNodesUpdater()
{
    qRegisterMetaType<QList<DhtServer>>("QList<DhtServer>");
    // Contains the builtin nodes list
    Q_INIT_RESOURCE(res);
}

void TestBootstrapNodesUpdater::testLocal()
{
    QList<DhtServer> defaultNodes = BootstrapNodeUpdater::loadDefaultBootstrapNodes();
    QVERIFY(defaultNodes.size() > 0);
}

const DhtServer* TestBootstrapNodesUpdater::byIpv4(const QList<DhtServer>& nodes,
                                                   const QString& ipv4)
{
    for (const DhtServer& node : nodes) {
        if (node.ipv4 == ipv4) {
            return &node;
        }
    }
    return nullptr;
}

void TestBootstrapNodesUpdater::theShippedListCarriesTiersAndTheFastSet()
{
    // KHANDAQ (28.11.2026): res/nodes.json as scripts/sync-all-bootstrap-nodes.py writes it.
    const QList<DhtServer> nodes = BootstrapNodeUpdater::loadDefaultBootstrapNodes();
    int fast = 0;
    for (const DhtServer& node : nodes) {
        fast += node.fast ? 1 : 0;
        QVERIFY2(node.asn != 0, qPrintable(node.publicKey.toString()));
    }
    QCOMPARE(fast, BootstrapPlanner::fastSetSize);
    QCOMPARE(nodes.first().tier, DhtServer::Tier::Ru);
    QCOMPARE(nodes.last().tier, DhtServer::Tier::Hosting);

    // What the scan saw: this Russian relay did not answer UDP, and that one answered UDP alone.
    const DhtServer* const tcpOnly = byIpv4(nodes, QStringLiteral("5.19.249.240"));
    if (!tcpOnly) {
        QFAIL("The list has no node at 5.19.249.240");
    }
    QVERIFY(!tcpOnly->statusUdp);
    QCOMPARE(tcpOnly->tier, DhtServer::Tier::Ru);
    QCOMPARE(tcpOnly->asn, quint32{41733});
    QVERIFY(tcpOnly->fast);
    const DhtServer* const udpOnly = byIpv4(nodes, QStringLiteral("91.146.66.26"));
    if (!udpOnly) {
        QFAIL("The list has no node at 91.146.66.26");
    }
    QVERIFY(udpOnly->statusUdp);
    QVERIFY(udpOnly->tcpPorts.empty());
    QVERIFY(!BootstrapPlanner::isRelay(*udpOnly));
    QCOMPARE(udpOnly->tier, DhtServer::Tier::Other);
}

void TestBootstrapNodesUpdater::theFirstPassOfTheShippedListIsItsFastSet()
{
    const QList<DhtServer> nodes = BootstrapNodeUpdater::loadDefaultBootstrapNodes();
    BootstrapPlanner planner;
    const BootstrapPlanner::Pass pass = planner.plan(nodes, {}, BootstrapPlanner::Options(), 0);
    QStringList relays;
    for (const BootstrapPlanner::Target& target : pass.relays) {
        relays << target.host + QLatin1Char(' ') + QString::number(target.port);
    }
    // The fast set in its order and on its first ports, Russia first; six of it in one pass.
    QCOMPARE(relays, (QStringList{QStringLiteral("95.181.230.108 3389"),
                                  QStringLiteral("5.19.249.240 3389"),
                                  QStringLiteral("119.59.101.63 443"),
                                  QStringLiteral("86.107.187.54 3389"),
                                  QStringLiteral("114.35.245.150 3389"),
                                  QStringLiteral("139.162.110.188 443")}));
    int hosting = 0;
    for (const BootstrapPlanner::Target& target : pass.udp) {
        hosting += target.tier == DhtServer::Tier::Hosting ? 1 : 0;
    }
    QCOMPARE(hosting, BootstrapPlanner::hostingUdpPerPass);
    QCOMPARE(pass.udp.front().host, QStringLiteral("95.181.230.108"));
}

void TestBootstrapNodesUpdater::aUserListWithoutTheNewFieldsStillLoads()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    const QString path = folder.filePath(QStringLiteral("bootstrapNodes.json"));
    QFile file(path);
    QVERIFY(file.open(QIODevice::WriteOnly | QIODevice::Text));
    // As a user writes one after the nodes.tox.chat format, without tier, asn or fast.
    file.write(R"({"nodes": [
        {"ipv4": "198.51.100.1", "ipv6": "-", "port": 33445, "tcp_ports": [3389],
         "public_key": "7E5668E0EE09E19F320AD47902419331FFEE147BB3606769CFBE921A2A2FD34C",
         "maintainer": "someone", "status_udp": false, "status_tcp": true},
        {"ipv4": "tox.example.org", "ipv6": "-", "port": 33445, "tcp_ports": [443],
         "public_key": "D46E97CF995DC1820B92B7D899E152A217D36ABE22730FEA4B6BF1BFC06C617C",
         "maintainer": "someone", "status_udp": true, "status_tcp": true,
         "tier": "hosting", "asn": 4200000000, "fast": true}
    ]})");
    file.close();
    const QList<DhtServer> nodes = BootstrapNodeUpdater::loadBootstrapNodes(path);
    QCOMPARE(nodes.size(), 2);
    QCOMPARE(nodes[0].tier, DhtServer::Tier::Other);
    QCOMPARE(nodes[0].asn, quint32{0});
    QVERIFY(!nodes[0].fast);
    QVERIFY(!nodes[0].statusUdp);
    QVERIFY(nodes[0].statusTcp);
    QCOMPARE(nodes[1].tier, DhtServer::Tier::Hosting);
    QCOMPARE(nodes[1].asn, quint32{4200000000u});
    QVERIFY(nodes[1].fast);
    // A name stays a name here: the core resolves it off the tox thread.
    QCOMPARE(nodes[1].ipv4, QStringLiteral("tox.example.org"));
}

QTEST_GUILESS_MAIN(TestBootstrapNodesUpdater)
#include "bsu_test.moc"
