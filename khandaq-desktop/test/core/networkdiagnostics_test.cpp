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

#include "src/core/networkdiagnostics.h"

#include <QDateTime>
#include <QRegularExpression>
#include <QSysInfo>
#include <QtTest/QtTest>

/**
 * The node count and the log for support (E4): the relays come from the report of
 * tox_get_all_tcp_relays in this toxcore fork (Messenger.c print_all_tcp_relays), each relay once
 * however many friends and groups use it; the log says states and counts, never an address.
 */
class TestNetworkDiagnostics : public QObject
{
    Q_OBJECT

private slots:
    void relaysAreCountedOncePerAddress();
    void groupRelaysAreTheOnesUnderTheGroups();
    void paddedPortsAndIpv6AddressesCount();
    void reportEndsAtItsFirstZeroByte();
    void otherLinesAreNotRelays();
    void friendRelaysAreTheOnesOfTheFriendsPart();
    void supportReportHasStatesAndCountsButNoAddresses();
    void relayUsesSayWhatUsesEachRelay();
    void diagnosticsSayTheNetworkButNoAddress();
    void diagnosticsOfANodeOnlineOrJustStarted();
    void theRestrictedModeAndItsSlowPassesAreSaid();
    void aPassSaysTheRelaysItDropped();
    void onlyTheLastPassesAreKept();
    void spansAreShort();
    void theAppIsDescribed();

private:
    /** A report as toxcore leaves it: the text in a buffer of zero bytes of the size it asks for. */
    static QByteArray report(const QByteArray& text);
};

QByteArray TestNetworkDiagnostics::report(const QByteArray& text)
{
    QByteArray buffer(NetworkDiagnostics::relayReportSize, '\0');
    buffer.replace(0, text.size(), text);
    buffer.resize(NetworkDiagnostics::relayReportSize);
    return buffer;
}

void TestNetworkDiagnostics::relaysAreCountedOncePerAddress()
{
    // The relay of the friends serves a group as well: one node, not two.
    const QByteArray text = "FRS:=================\n"
                            "port=33445 ip=127.0.0.1\n"
                            "port=33445 ip=198.51.100.20\n"
                            "FRS:NUM:2\n"
                            "GRP:=================\n"
                            "port=33445 ip=127.0.0.1\n"
                            "GRP:NUM:1\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::relayCount(report(text)), 2);

    // The same host on another port is another relay.
    const QByteArray twoPorts = "FRS:=================\n"
                                "port=33445 ip=198.51.100.20\n"
                                "port= 3389 ip=198.51.100.20\n"
                                "FRS:NUM:2\n"
                                "GRP:=================\n"
                                "GRP:NUM:0\n"
                                "END:=================\n";
    QCOMPARE(NetworkDiagnostics::relayCount(report(twoPorts)), 2);

    const QByteArray none = "FRS:=================\nFRS:NUM:0\nGRP:=================\nGRP:NUM:0\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::relayCount(report(none)), 0);
    QCOMPARE(NetworkDiagnostics::relayCount(QByteArray()), 0);
}

void TestNetworkDiagnostics::groupRelaysAreTheOnesUnderTheGroups()
{
    // The friends reach two relays, the groups one of them.
    const QByteArray text = "FRS:=================\n"
                            "port=33445 ip=127.0.0.1\n"
                            "port=33445 ip=198.51.100.20\n"
                            "FRS:NUM:2\n"
                            "GRP:=================\n"
                            "port=33445 ip=127.0.0.1\n"
                            "port=33445 ip=127.0.0.1\n"
                            "GRP:NUM:2\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::groupRelayCount(report(text)), 1);

    // UDP works: the friends keep a relay, the groups have none to fall back on.
    const QByteArray none = "FRS:=================\n"
                            "port=33445 ip=198.51.100.20\n"
                            "FRS:NUM:1\n"
                            "GRP:=================\n"
                            "GRP:NUM:0\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::groupRelayCount(report(none)), 0);
    QCOMPARE(NetworkDiagnostics::relayCount(report(none)), 1);
    QCOMPARE(NetworkDiagnostics::groupRelayCount(QByteArray()), 0);
}

void TestNetworkDiagnostics::paddedPortsAndIpv6AddressesCount()
{
    // %5d pads a short port with spaces; an IPv6 address toxcore could not print still names a
    // relay that is connected.
    const QByteArray text = "FRS:=================\n"
                            "port=  443 ip=203.0.113.7\n"
                            "port=33445 ip=2001:db8::1\n"
                            "port=33445 ip=<error in ipv6\n"
                            "FRS:NUM:3\n"
                            "GRP:=================\n"
                            "port=33445 ip=2001:db8::1\n"
                            "GRP:NUM:1\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::relayCount(report(text)), 3);
}

void TestNetworkDiagnostics::reportEndsAtItsFirstZeroByte()
{
    // Whatever stands after the end of the text is not part of the report.
    QByteArray buffer = report("FRS:=================\nport=33445 ip=127.0.0.1\nFRS:NUM:1\n");
    const QByteArray stale = "port=33445 ip=198.51.100.20\n";
    buffer.replace(200, stale.size(), stale);
    QCOMPARE(NetworkDiagnostics::relayCount(buffer), 1);

    // A report that fills its buffer without a zero byte is read whole.
    QByteArray full("port=33445 ip=127.0.0.1\n");
    QCOMPARE(NetworkDiagnostics::relayCount(full), 1);
}

void TestNetworkDiagnostics::otherLinesAreNotRelays()
{
    const QByteArray text = "FRS:NUM:5\n"
                            "port=abc ip=127.0.0.1\n"
                            "ip=127.0.0.1\n"
                            "port=33445\n"
                            "port=33445 ip=\n"
                            "\n"
                            "END:=================\n";
    QCOMPARE(NetworkDiagnostics::relayCount(report(text)), 0);
}

void TestNetworkDiagnostics::friendRelaysAreTheOnesOfTheFriendsPart()
{
    // KHANDAQ (28.11.2026): the relays tox_add_tcp_relay added, which the bootstrap passes look at.
    const QByteArray text = "FRS:=================\n"
                            "port= 3389 ip=95.181.230.108\n"
                            "port=  443 ip=2001:db8::1\n"
                            "port= 3389 ip=95.181.230.108\n"
                            "port=33445 ip=<error in ipv6\n"
                            "FRS:NUM:4\n"
                            "GRP:=================\n"
                            "port=33445 ip=198.51.100.20\n"
                            "GRP:NUM:1\n"
                            "END:=================\n";
    const std::vector<NetworkDiagnostics::Relay> relays =
        NetworkDiagnostics::friendRelays(report(text));
    QCOMPARE(relays.size(), size_t{3});
    QCOMPARE(relays[0].host, QStringLiteral("95.181.230.108"));
    QCOMPARE(relays[0].port, quint16{3389});
    QCOMPARE(relays[1].host, QStringLiteral("2001:db8::1"));
    QCOMPARE(relays[1].port, quint16{443});
    QCOMPARE(relays[2].host, QStringLiteral("<error in ipv6"));
    QVERIFY(NetworkDiagnostics::friendRelays(QByteArray()).empty());
    // The counts stay what they were.
    QCOMPARE(NetworkDiagnostics::relayCount(report(text)), 4);
    QCOMPARE(NetworkDiagnostics::groupRelayCount(report(text)), 1);
}

void TestNetworkDiagnostics::supportReportHasStatesAndCountsButNoAddresses()
{
    NetworkDiagnostics::logEvent(QStringLiteral("reconnect_manual"),
                                 QStringLiteral("asked for in Settings"));
    NetworkDiagnostics::Snapshot now;
    now.selfConnection = 1;
    now.internet = true;
    now.relays = 3;
    now.directContacts = 2;
    const QString said = NetworkDiagnostics::supportReport(now);
    QVERIFY2(said.startsWith(QStringLiteral("--- network ---\n")), qPrintable(said));
    QVERIFY(said.contains(QStringLiteral("\nself_connection=tcp\n")));
    QVERIFY(said.contains(QStringLiteral("\ninternet=yes\n")));
    QVERIFY(said.contains(QStringLiteral("\nrelays=3\n")));
    QVERIFY(said.contains(QStringLiteral("\ndirect_contacts=2\n")));
    QVERIFY(said.contains(QStringLiteral("\n--- network events ---\n")));
    QVERIFY(said.contains(QStringLiteral("[reconnect_manual] asked for in Settings")));
    QVERIFY(said.endsWith(QLatin1Char('\n')));

    // No address of any kind: neither IPv4 nor IPv6 nor a port. The times of the events have
    // three groups between colons; an IPv6 address has a double colon or more groups.
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b"))));
    QVERIFY(!said.contains(QStringLiteral("::")));
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("([0-9a-fA-F]{1,4}:){4,}"))));
    QVERIFY(!said.contains(QStringLiteral("port=")));
    QVERIFY(!said.contains(QStringLiteral("ip=")));

    now.selfConnection = 2;
    QVERIFY(
        NetworkDiagnostics::supportReport(now).contains(QStringLiteral("\nself_connection=udp\n")));
    now.selfConnection = 0;
    now.internet = false;
    const QString offline = NetworkDiagnostics::supportReport(now);
    QVERIFY(offline.contains(QStringLiteral("\nself_connection=none\n")));
    QVERIFY(offline.contains(QStringLiteral("\ninternet=no\n")));
}

void TestNetworkDiagnostics::relayUsesSayWhatUsesEachRelay()
{
    // KHANDAQ (28.11.2026, C10): each relay once, in its order, with what uses it.
    const QByteArray text = "FRS:=================\n"
                            "port=  443 ip=95.181.230.108\n"
                            "port= 3389 ip=198.51.100.20\n"
                            "port=  443 ip=95.181.230.108\n"
                            "FRS:NUM:3\n"
                            "GRP:=================\n"
                            "port=  443 ip=95.181.230.108\n"
                            "port=33445 ip=2001:db8::1\n"
                            "GRP:NUM:2\n"
                            "END:=================\n";
    const std::vector<NetworkDiagnostics::RelayUse> uses =
        NetworkDiagnostics::relayUses(report(text));
    QCOMPARE(uses.size(), size_t{3});
    QCOMPARE(uses[0].relay.host, QStringLiteral("95.181.230.108"));
    QCOMPARE(uses[0].relay.port, quint16{443});
    QVERIFY(uses[0].node && uses[0].groups);
    QCOMPARE(uses[1].relay.host, QStringLiteral("198.51.100.20"));
    QCOMPARE(uses[1].relay.port, quint16{3389});
    QVERIFY(uses[1].node && !uses[1].groups);
    QCOMPARE(uses[2].relay.host, QStringLiteral("2001:db8::1"));
    QVERIFY(!uses[2].node && uses[2].groups);
    QVERIFY(NetworkDiagnostics::relayUses(QByteArray()).empty());
}

void TestNetworkDiagnostics::diagnosticsSayTheNetworkButNoAddress()
{
    NetworkDiagnostics::Diagnostics now;
    // 28.11.2026, 18:05:12 UTC, read in Moscow.
    now.nowWallMs =
        QDateTime(QDate(2026, 11, 28), QTime(18, 5, 12), Qt::UTC).toMSecsSinceEpoch();
    now.utcOffsetSeconds = 3 * 3600;
    now.app = QStringLiteral("v0.2.82 (1e416c1a7f3b)");
    now.os = QStringLiteral("macOS 26.1 (darwin 25.6.0, arm64)");
    now.toxcore = QStringLiteral("0.2.20");
    now.qt = QStringLiteral("5.15.19");
    now.sodium = QStringLiteral("1.0.20");
    now.uptimeMs = (62 * 60 + 5) * 1000;
    now.selfConnection = 0;
    now.sinceWallMs = now.nowWallMs - 190 * 1000;
    now.internet = true;
    now.udp = false;
    now.ipv6 = true;
    now.proxy = QStringLiteral("socks5");
    now.restricted = QStringLiteral("no episodes=0");
    now.reconnectAttempt = 4;
    const auto relay = [](const char* tier, quint16 port, bool fast, bool node, bool groups) {
        NetworkDiagnostics::DiagnosedRelay made;
        made.tier = QLatin1String(tier);
        made.port = port;
        made.fast = fast;
        made.node = node;
        made.groups = groups;
        return made;
    };
    now.relays = {relay("ru", 443, true, true, true), relay("unlisted", 33445, false, false, true),
                  relay("other", 3389, false, true, false)};
    NetworkDiagnostics::PassRecord first;
    first.wallMs = now.nowWallMs - 30 * 1000;
    first.reason = QStringLiteral("start");
    first.tookMs = 3;
    first.udpAccepted = 14;
    first.udpTotal = 14;
    first.relaysAdded = 6;
    NetworkDiagnostics::PassRecord second;
    second.wallMs = now.nowWallMs - 15 * 1000;
    second.reason = QStringLiteral("offline");
    second.tookMs = 1;
    second.udpAccepted = 13;
    second.udpTotal = 14;
    second.relaysAdded = 4;
    second.connected = 1;
    second.settling = 2;
    second.resting = 1;
    now.passes = {first, second};

    const QString said = NetworkDiagnostics::diagnosticsReport(now);
    QCOMPARE(said, QStringLiteral("--- khandaq network diagnostics ---\n"
                                  "time=2026-11-28 21:05:12 +0300\n"
                                  "app=v0.2.82 (1e416c1a7f3b)\n"
                                  "os=macOS 26.1 (darwin 25.6.0, arm64)\n"
                                  "toxcore=0.2.20 qt=5.15.19 sodium=1.0.20\n"
                                  "uptime=1h02m\n"
                                  "--- network ---\n"
                                  "self_connection=none\n"
                                  "offline_for=3m10s\n"
                                  "internet=yes\n"
                                  "transport=tcp_only\n"
                                  "ipv6=yes\n"
                                  "ipv6_only=no\n"
                                  "proxy=socks5\n"
                                  "restricted=no episodes=0\n"
                                  "reconnect_attempt=4\n"
                                  "--- relays ---\n"
                                  "relays=3\n"
                                  "relay tier=ru port=443 fast=yes use=node+groups\n"
                                  "relay tier=unlisted port=33445 fast=no use=groups\n"
                                  "relay tier=other port=3389 fast=no use=node\n"
                                  "--- passes, the last 2 ---\n"
                                  "pass=21:04:42 gap=- kind=full reason=start took_ms=3 "
                                  "udp=14/14 relays_added=6 connected=0 settling=0 resting=0\n"
                                  "pass=21:04:57 gap=15s kind=full reason=offline took_ms=1 "
                                  "udp=13/14 relays_added=4 connected=1 settling=2 resting=1\n"));

    // Neither an address of either family nor a key: the tiers and the ports say enough.
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b"))));
    QVERIFY(!said.contains(QStringLiteral("::")));
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("([0-9a-fA-F]{1,4}:){4,}"))));
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("[0-9A-Fa-f]{32}"))));
    QVERIFY(!said.contains(QStringLiteral("ip=")));
}

void TestNetworkDiagnostics::diagnosticsOfANodeOnlineOrJustStarted()
{
    NetworkDiagnostics::Diagnostics now;
    now.nowWallMs = QDateTime(QDate(2026, 11, 28), QTime(9, 0), Qt::UTC).toMSecsSinceEpoch();
    now.selfConnection = 2;
    now.sinceWallMs = now.nowWallMs - (2 * 86400 + 3 * 3600) * 1000LL;
    now.udp = true;
    // KHANDAQ (28.11.2026, rule 7): on an IPv6-only network every node is asked on IPv6.
    now.ipv6Only = true;
    now.proxy = QStringLiteral("none");
    // What a library or the system writes stays on its line; what it does not write is unknown.
    now.os = QStringLiteral(" Linux\nMint ");
    const QString online = NetworkDiagnostics::diagnosticsReport(now);
    QVERIFY(online.contains(QStringLiteral("\ntime=2026-11-28 09:00:00 +0000\n")));
    QVERIFY(online.contains(QStringLiteral("\nself_connection=udp\nonline_for=2d03h\n")));
    QVERIFY(online.contains(QStringLiteral("\ninternet=no\ntransport=udp\n")));
    QVERIFY(online.contains(QStringLiteral("\nos=Linux Mint\n")));
    QVERIFY(online.contains(QStringLiteral("\napp=unknown\n")));
    QVERIFY(online.contains(QStringLiteral("\ntoxcore=unknown qt=unknown sodium=unknown\n")));
    QVERIFY(online.contains(QStringLiteral("\nuptime=unknown\n")));
    QVERIFY(online.contains(
        QStringLiteral("\nipv6=yes\nipv6_only=yes\nproxy=none\nrestricted=unknown\n")));
    QVERIFY(online.endsWith(QStringLiteral("\n--- relays ---\nrelays=0\n"
                                           "--- passes, the last 0 ---\n")));

    now.selfConnection = 1;
    now.sinceWallMs = -1;
    now.utcOffsetSeconds = -(4 * 3600 + 30 * 60);
    const QString started = NetworkDiagnostics::diagnosticsReport(now);
    QVERIFY(started.contains(QStringLiteral("\ntime=2026-11-28 04:30:00 -0430\n")));
    QVERIFY(started.contains(QStringLiteral("\nself_connection=tcp\nonline_for=since start\n")));
}

/**
 * KHANDAQ (28.11.2026, C5): the restricted-network mode as RestrictedNetworkMode::summary says it,
 * and its slow passes, of the fast set only.
 */
void TestNetworkDiagnostics::theRestrictedModeAndItsSlowPassesAreSaid()
{
    NetworkDiagnostics::Diagnostics now;
    now.nowWallMs = QDateTime(QDate(2026, 11, 28), QTime(18, 5, 12), Qt::UTC).toMSecsSinceEpoch();
    now.sinceWallMs = now.nowWallMs - (8 * 60 + 10) * 1000;
    now.proxy = QStringLiteral("none");
    now.restricted = QStringLiteral("yes for=5m10s episodes=1 pace=slow next_pass_in=1m05s");
    NetworkDiagnostics::PassRecord full;
    full.wallMs = now.nowWallMs - 5 * 60 * 1000;
    full.reason = QStringLiteral("offline");
    NetworkDiagnostics::PassRecord slow;
    slow.wallMs = now.nowWallMs - (2 * 60 + 5) * 1000;
    slow.fastOnly = true;
    slow.reason = QStringLiteral("restricted");
    slow.udpAccepted = 6;
    slow.udpTotal = 6;
    slow.relaysAdded = 4;
    now.passes = {full, slow};
    const QString said = NetworkDiagnostics::diagnosticsReport(now);
    QVERIFY2(said.contains(QStringLiteral(
                 "\nproxy=none\nrestricted=yes for=5m10s episodes=1 pace=slow next_pass_in=1m05s\n"
                 "reconnect_attempt=0\n")),
             qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("\npass=18:00:12 gap=- kind=full reason=offline ")),
             qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("\npass=18:03:07 gap=2m55s kind=fast reason=restricted "
                                          "took_ms=0 udp=6/6 relays_added=4 connected=0 "
                                          "settling=0 resting=0\n")),
             qPrintable(said));
}

/**
 * KHANDAQ (30.11.2026, C2, docs/NETWORK.md rule 16): an offline pass first has toxcore drop the
 * relays that keep stalling. Its line says how many it dropped, and names them by the first 8
 * digits of their keys, as the logs do; a pass of a node online asks for no drop, and says none.
 */
void TestNetworkDiagnostics::aPassSaysTheRelaysItDropped()
{
    NetworkDiagnostics::Diagnostics now;
    now.nowWallMs = QDateTime(QDate(2026, 11, 30), QTime(9, 0), Qt::UTC).toMSecsSinceEpoch();
    NetworkDiagnostics::PassRecord online;
    online.wallMs = now.nowWallMs - 45 * 1000;
    online.reason = QStringLiteral("manual");
    NetworkDiagnostics::PassRecord none;
    none.wallMs = now.nowWallMs - 30 * 1000;
    none.reason = QStringLiteral("offline");
    none.dropped = 0;
    NetworkDiagnostics::PassRecord two = none;
    two.wallMs = now.nowWallMs - 15 * 1000;
    two.dropped = 2;
    two.droppedKeys = QStringList{QStringLiteral("1A2B3C4D"), QStringLiteral("5E6F7A8B")};
    now.passes = {online, none, two};
    const QString said = NetworkDiagnostics::diagnosticsReport(now);
    QVERIFY2(said.contains(QStringLiteral("\npass=08:59:15 gap=- kind=full reason=manual took_ms=0 "
                                          "udp=0/0 relays_added=0 connected=0 settling=0 "
                                          "resting=0\n")),
             qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("\npass=08:59:30 gap=15s kind=full reason=offline "
                                          "took_ms=0 udp=0/0 relays_added=0 connected=0 "
                                          "settling=0 resting=0 dropped=0\n")),
             qPrintable(said));
    QVERIFY2(said.contains(QStringLiteral("\npass=08:59:45 gap=15s kind=full reason=offline "
                                          "took_ms=0 udp=0/0 relays_added=0 connected=0 "
                                          "settling=0 resting=0 dropped=2 "
                                          "dropped_keys=1A2B3C4D,5E6F7A8B\n")),
             qPrintable(said));
    QVERIFY(!said.contains(QRegularExpression(QStringLiteral("[0-9A-Fa-f]{32}"))));
    // The line of the pass in the log ends as its line here does.
    QCOMPARE(NetworkDiagnostics::droppedOf(two),
             QStringLiteral(" dropped=2 dropped_keys=1A2B3C4D,5E6F7A8B"));
    QCOMPARE(NetworkDiagnostics::droppedOf(none), QStringLiteral(" dropped=0"));
    QVERIFY(NetworkDiagnostics::droppedOf(online).isEmpty());
}

void TestNetworkDiagnostics::onlyTheLastPassesAreKept()
{
    for (int i = 0; i < NetworkDiagnostics::keptPasses + 3; ++i) {
        NetworkDiagnostics::PassRecord pass;
        pass.wallMs = 1000LL * i;
        pass.reason = QString::number(i);
        NetworkDiagnostics::recordPass(pass);
    }
    const std::vector<NetworkDiagnostics::PassRecord> kept = NetworkDiagnostics::recentPasses();
    QCOMPARE(kept.size(), static_cast<size_t>(NetworkDiagnostics::keptPasses));
    // The oldest first.
    QCOMPARE(kept.front().reason, QStringLiteral("3"));
    QCOMPARE(kept.back().reason, QString::number(NetworkDiagnostics::keptPasses + 2));
}

void TestNetworkDiagnostics::spansAreShort()
{
    QCOMPARE(NetworkDiagnostics::duration(0), QStringLiteral("0s"));
    QCOMPARE(NetworkDiagnostics::duration(45999), QStringLiteral("45s"));
    QCOMPARE(NetworkDiagnostics::duration(60000), QStringLiteral("1m00s"));
    QCOMPARE(NetworkDiagnostics::duration(190000), QStringLiteral("3m10s"));
    QCOMPARE(NetworkDiagnostics::duration(3600000), QStringLiteral("1h00m"));
    QCOMPARE(NetworkDiagnostics::duration(3720000), QStringLiteral("1h02m"));
    QCOMPARE(NetworkDiagnostics::duration(86400000), QStringLiteral("1d00h"));
    QCOMPARE(NetworkDiagnostics::duration((2 * 86400 + 3 * 3600) * 1000LL),
             QStringLiteral("2d03h"));
    QCOMPARE(NetworkDiagnostics::duration(-1), QStringLiteral("unknown"));
}

void TestNetworkDiagnostics::theAppIsDescribed()
{
    const qint64 before = QDateTime::currentMSecsSinceEpoch();
    const NetworkDiagnostics::Diagnostics app = NetworkDiagnostics::describeApp();
    QVERIFY(app.nowWallMs >= before);
    QVERIFY(app.nowWallMs <= QDateTime::currentMSecsSinceEpoch());
    QCOMPARE(app.utcOffsetSeconds, QDateTime::fromMSecsSinceEpoch(app.nowWallMs).offsetFromUtc());
    QVERIFY(!app.app.isEmpty());
    QVERIFY2(app.os.contains(QSysInfo::kernelType()), qPrintable(app.os));
    const QRegularExpression version(QStringLiteral("^\\d+\\.\\d+\\.\\d+$"));
    QVERIFY2(version.match(app.toxcore).hasMatch(), qPrintable(app.toxcore));
    QCOMPARE(app.qt, QString::fromLatin1(qVersion()));
    QVERIFY(!app.sodium.isEmpty());
    QVERIFY(app.uptimeMs >= 0);
}

QTEST_GUILESS_MAIN(TestNetworkDiagnostics)
#include "networkdiagnostics_test.moc"
