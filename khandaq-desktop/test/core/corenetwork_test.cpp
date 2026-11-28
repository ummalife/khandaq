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
#include "src/core/toxoptions.h"

#include <QMutex>
#include <QMutexLocker>
#include <QStringList>
#include <QtTest/QtTest>

#include <memory>

namespace {
constexpr int passTimeoutMs = 10000;

/** The messages logged while a test captures them, from any thread. */
QMutex capturedMutex;
QStringList captured;
QtMessageHandler previousHandler = nullptr;

void capture(QtMsgType type, const QMessageLogContext& context, const QString& message)
{
    {
        const QMutexLocker locker(&capturedMutex);
        captured << message;
    }
    if (previousHandler) {
        previousHandler(type, context, message);
    }
}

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
} // namespace

/**
 * KHANDAQ (28.11.2026, review of desktop wave 1): what a running core does when the system tells
 * of its network, and what it logs of a proxy. The node list holds the loopback alone, so the
 * routes toward it name no network on any machine (NetworkLook), and no pass reaches beyond it.
 */
class TestCoreNetwork : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void aChangeOnTheSameNetworkAsksAPassWithoutStartingOver();
    void connectAgainRightAfterAChangeOfNetworkStillAsks();
    void aProxyIsLoggedByItsKindAlone();

private:
    /** A core that runs, after the first pass of its loop. */
    ToxCorePtr startedCore();

    MockSettings settings;
    MockBootstrapListGenerator nodes;
};

void TestCoreNetwork::initTestCase()
{
    settings.setProxyAddr(QString());
    settings.setProxyPort(0);
    settings.setProxyType(MockSettings::ProxyType::ptNone);
    DhtServer loopback;
    loopback.ipv4 = QStringLiteral("127.0.0.1");
    loopback.publicKey = ToxPk(QStringLiteral("1").rightJustified(64, QLatin1Char('0')));
    loopback.statusUdp = true;
    loopback.statusTcp = true;
    loopback.udpPort = 9;
    loopback.tcpPorts = {9};
    nodes.setBootstrapNodes({loopback});
}

ToxCorePtr TestCoreNetwork::startedCore()
{
    const QString mark = markLog();
    Core::ToxCoreErrors error = Core::ToxCoreErrors::FAILED_TO_START;
    ToxCorePtr core = Core::makeToxCore(QByteArray(), settings, nodes, &error);
    if (!core) {
        return core;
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
    // are: it starts nothing over.
    const ToxCorePtr core = startedCore();
    if (!core) {
        QFAIL("The core did not start");
    }
    const QString mark = markLog();
    QVERIFY(QMetaObject::invokeMethod(core.get(), "onNetworkConfigurationChanged",
                                      Qt::QueuedConnection));
    QTRY_VERIFY_WITH_TIMEOUT(loggedAfter(mark, QStringLiteral("bootstrap_pass"),
                                         QStringLiteral(" reason=network_config ")),
                             passTimeoutMs);
}

void TestCoreNetwork::connectAgainRightAfterAChangeOfNetworkStillAsks()
{
    // KHANDAQ (liveness rule 13): the person's Connect again has a clock of its own: a change of
    // network a moment before, which ran a pass of its own, holds it back no more.
    const ToxCorePtr core = startedCore();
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
    // person's own server perhaps, never does.
    MockSettings proxied;
    proxied.setProxyType(MockSettings::ProxyType::ptSOCKS5);
    proxied.setProxyAddr(QStringLiteral("203.0.113.7"));
    proxied.setProxyPort(1080);
    {
        const QMutexLocker locker(&capturedMutex);
        captured.clear();
    }
    previousHandler = qInstallMessageHandler(capture);
    const std::unique_ptr<ToxOptions> socks = ToxOptions::makeToxOptions(QByteArray(), proxied);
    proxied.setProxyType(MockSettings::ProxyType::ptHTTP);
    proxied.setProxyAddr(QStringLiteral("203.0.113.7.") + QString(300, QLatin1Char('a')));
    const std::unique_ptr<ToxOptions> tooLong = ToxOptions::makeToxOptions(QByteArray(), proxied);
    qInstallMessageHandler(previousHandler);
    QVERIFY(socks);
    QVERIFY(tooLong);
    const QMutexLocker locker(&capturedMutex);
    const QString said = captured.join(QLatin1Char('\n'));
    QVERIFY2(!said.contains(QStringLiteral("203.0.113.7")), qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("SOCKS5")), qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("too long")), qPrintable(said));
}

QTEST_GUILESS_MAIN(TestCoreNetwork)
#include "corenetwork_test.moc"
