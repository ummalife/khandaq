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

#include "src/core/toxlogger.h"

#include <QtTest/QtTest>

#include <vector>

namespace {

struct Heard
{
    QtMsgType type;
    QString text;
};

std::vector<Heard> heard;

void hear(QtMsgType type, const QMessageLogContext&, const QString& text)
{
    heard.push_back(Heard{type, text});
}

}  // namespace

/**
 * KHANDAQ (28.11.2026): the log the person can save or copy names no relay or peer address,
 * whatever toxcore writes into it.
 */
class TestToxLogger : public QObject
{
    Q_OBJECT

private slots:
    void toxcoreReachesTheLogWithoutAddresses();
    void addressesAreLeftOut();
    void theRestStays();
};

void TestToxLogger::toxcoreReachesTheLogWithoutAddresses()
{
    heard.clear();
    const QtMessageHandler before = qInstallMessageHandler(hear);
    ToxLogger::onLogMessage(nullptr, TOX_LOG_LEVEL_ERROR, "toxcore/network.c", 1760, "net_connect",
                            "failed to connect to 198.51.100.7:443: 61 (Connection refused)",
                            nullptr);
    ToxLogger::onLogMessage(nullptr, TOX_LOG_LEVEL_INFO, "toxcore/group_chats.c", 6217,
                            "follow_moved_gc_peer",
                            "Group peer moved from 203.0.113.5:33445 to 203.0.113.6:3389", nullptr);
    // Trace, the packets with their addresses, never reaches the log.
    ToxLogger::onLogMessage(nullptr, TOX_LOG_LEVEL_TRACE, "toxcore/network.c", 1, "loglogdata",
                            "send 203.0.113.6:3389", nullptr);
    qInstallMessageHandler(before);
    QCOMPARE(heard.size(), size_t{2});
    QCOMPARE(heard[0].type, QtCriticalMsg);
    QCOMPARE(heard[0].text,
             QStringLiteral("failed to connect to <address>:443: 61 (Connection refused)"));
    QCOMPARE(heard[1].type, QtInfoMsg);
    QCOMPARE(heard[1].text,
             QStringLiteral("Group peer moved from <address>:33445 to <address>:3389"));
}

void TestToxLogger::addressesAreLeftOut()
{
    using ToxLogger::withoutAddresses;
    // network.c, net_connect: a relay, or the proxy, by its address and port. An IPv6 address
    // comes without brackets, so its port goes with it.
    QCOMPARE(withoutAddresses(
                 QStringLiteral("failed to connect to 198.51.100.7:443: 61 (Connection refused)")),
             QStringLiteral("failed to connect to <address>:443: 61 (Connection refused)"));
    QCOMPARE(withoutAddresses(
                 QStringLiteral("failed to connect to 2001:db8::7:443: 65 (No route to host)")),
             QStringLiteral("failed to connect to <address>: 65 (No route to host)"));
    // group_chats.c, the address of a peer of a group, twice.
    QCOMPARE(withoutAddresses(
                 QStringLiteral("Group peer moved from 203.0.113.5:33445 to 203.0.113.6:3389")),
             QStringLiteral("Group peer moved from <address>:33445 to <address>:3389"));
    QCOMPARE(withoutAddresses(QStringLiteral("connecting socket 41 to 2001:db8:1:2:3:4:5:6:443")),
             QStringLiteral("connecting socket 41 to <address>:443"));
    QCOMPARE(withoutAddresses(QStringLiteral("mapped ::ffff:198.51.100.7")),
             QStringLiteral("mapped <address>"));
    QCOMPARE(withoutAddresses(QStringLiteral("(2001:db8::1)")), QStringLiteral("(<address>)"));
}

void TestToxLogger::theRestStays()
{
    using ToxLogger::withoutAddresses;
    for (const QString& said :
         {QStringLiteral("Failed to copy TCP relay"), QStringLiteral("toxcore 0.2.19 at 12:34:56"),
          QStringLiteral("TCP_connection.c:1682"), QStringLiteral("Messenger::kill 1.2.3"),
          QStringLiteral("key 3F:AB")}) {
        QCOMPARE(withoutAddresses(said), said);
    }
}

QTEST_GUILESS_MAIN(TestToxLogger)
#include "toxlogger_test.moc"
