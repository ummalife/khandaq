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

#include "src/core/bootstraphosts.h"

#include <QHostAddress>
#include <QVector>
#include <QtTest/QtTest>

namespace {
const QString name = QStringLiteral("tox.example.org");

/** A lookup the hosts started. */
struct Lookup
{
    QString name;
    int round = 0;
};

QList<QHostAddress> addresses(std::initializer_list<const char*> literals)
{
    QList<QHostAddress> made;
    for (const char* const literal : literals) {
        made << QHostAddress(QString::fromLatin1(literal));
    }
    return made;
}
} // namespace

/**
 * KHANDAQ (28.11.2026, rule 8, review of desktop wave 1): the names of a user's node list, looked
 * up off the tox thread: what a lookup found stands for its name, a lookup that found nothing is
 * asked again at the next pass, and a change of network forgets every result while a lookup on
 * its way is never asked twice.
 */
class TestBootstrapHosts : public QObject
{
    Q_OBJECT

private slots:
    void init();
    void aLiteralIsItsOwnAddress();
    void aNameStandsForWhatItsLookupFound();
    void aPassWaitsForTheLastLookupOnItsWay();
    void aLookupThatFoundNothingIsAskedAgainAtTheNextPass();
    void aChangeOfNetworkForgetsEveryResult();
    void aLookupOnItsWayIsNotAskedAgainHoweverOftenTheNetworkChanges();

private:
    QVector<Lookup> lookups;
    BootstrapHosts::StartLookup recorder();
};

BootstrapHosts::StartLookup TestBootstrapHosts::recorder()
{
    return [this](const QString& asked, int round) {
        Lookup lookup;
        lookup.name = asked;
        lookup.round = round;
        lookups.append(lookup);
    };
}

void TestBootstrapHosts::init()
{
    lookups.clear();
}

void TestBootstrapHosts::aLiteralIsItsOwnAddress()
{
    BootstrapHosts hosts(recorder());
    QCOMPARE(hosts.literalOf(QStringLiteral("198.51.100.1"), false, 0),
             QStringLiteral("198.51.100.1"));
    QCOMPARE(hosts.literalOf(QStringLiteral("2001:db8::1"), true, 0),
             QStringLiteral("2001:db8::1"));
    QCOMPARE(hosts.literalOf(QString(), false, 0), QString());
    QVERIFY(lookups.isEmpty());
}

void TestBootstrapHosts::aNameStandsForWhatItsLookupFound()
{
    BootstrapHosts hosts(recorder());
    QCOMPARE(hosts.literalOf(name, false, 0), QString());
    QCOMPARE(lookups.size(), 1);
    QCOMPARE(lookups[0].name, name);
    // The next pass, the lookup still on its way: no second one.
    QCOMPARE(hosts.literalOf(name, true, 1000), QString());
    QCOMPARE(lookups.size(), 1);
    // Found: a pass takes them now, each of its family.
    QVERIFY(hosts.resolved(name, lookups[0].round, addresses({"198.51.100.7", "2001:db8::7"}),
                           2000));
    QCOMPARE(hosts.literalOf(name, false, 3000), QStringLiteral("198.51.100.7"));
    QCOMPARE(hosts.literalOf(name, true, 3000), QStringLiteral("2001:db8::7"));
    QCOMPARE(lookups.size(), 1);
    // Due again: what was found stands meanwhile, and a name found again is no news for a pass.
    QCOMPARE(hosts.literalOf(name, false, 2000 + BootstrapHosts::refreshMs),
             QStringLiteral("198.51.100.7"));
    QCOMPARE(lookups.size(), 2);
    QVERIFY(!hosts.resolved(name, lookups[1].round, addresses({"198.51.100.8"}),
                            3000 + BootstrapHosts::refreshMs));
    QCOMPARE(hosts.literalOf(name, false, 4000 + BootstrapHosts::refreshMs),
             QStringLiteral("198.51.100.8"));
    QCOMPARE(hosts.literalOf(name, true, 4000 + BootstrapHosts::refreshMs), QString());
}

void TestBootstrapHosts::aPassWaitsForTheLastLookupOnItsWay()
{
    BootstrapHosts hosts(recorder());
    const QString other = QStringLiteral("tox6.example.org");
    hosts.literalOf(name, false, 0);
    hosts.literalOf(other, true, 0);
    QCOMPARE(lookups.size(), 2);
    QVERIFY(!hosts.resolved(name, lookups[0].round, addresses({"198.51.100.7"}), 1000));
    // The other found nothing, and yet the first is news: the pass comes now.
    QVERIFY(hosts.resolved(other, lookups[1].round, {}, 2000));
}

void TestBootstrapHosts::aLookupThatFoundNothingIsAskedAgainAtTheNextPass()
{
    BootstrapHosts hosts(recorder());
    hosts.literalOf(name, false, 0);
    QVERIFY(!hosts.resolved(name, lookups[0].round, {}, 1000));
    // Not kept: the next pass asks again, not 10 minutes later.
    QCOMPARE(hosts.literalOf(name, false, 2000), QString());
    QCOMPARE(lookups.size(), 2);
    QVERIFY(hosts.resolved(name, lookups[1].round, addresses({"198.51.100.7"}), 3000));
    // A refresh that finds nothing keeps what was found before, and the next pass asks again.
    const qint64 due = 3000 + BootstrapHosts::refreshMs;
    QCOMPARE(hosts.literalOf(name, false, due), QStringLiteral("198.51.100.7"));
    QCOMPARE(lookups.size(), 3);
    QVERIFY(!hosts.resolved(name, lookups[2].round, {}, due + 1000));
    QCOMPARE(hosts.literalOf(name, false, due + 2000), QStringLiteral("198.51.100.7"));
    QCOMPARE(lookups.size(), 4);
}

void TestBootstrapHosts::aChangeOfNetworkForgetsEveryResult()
{
    BootstrapHosts hosts(recorder());
    hosts.literalOf(name, false, 0);
    QVERIFY(hosts.resolved(name, lookups[0].round, addresses({"198.51.100.7"}), 1000));
    QCOMPARE(hosts.literalOf(name, false, 2000), QStringLiteral("198.51.100.7"));
    // On another network the name may stand for other addresses, or resolve where it did not.
    hosts.forget();
    QCOMPARE(hosts.literalOf(name, false, 3000), QString());
    QCOMPARE(lookups.size(), 2);
    QVERIFY(lookups[1].round != lookups[0].round);
    // Found on this network: news for a pass again.
    QVERIFY(hosts.resolved(name, lookups[1].round, addresses({"203.0.113.7"}), 4000));
    QCOMPARE(hosts.literalOf(name, false, 5000), QStringLiteral("203.0.113.7"));
}

void TestBootstrapHosts::aLookupOnItsWayIsNotAskedAgainHoweverOftenTheNetworkChanges()
{
    // Wi-Fi that comes and goes while DNS is slow: every change would start another lookup of the
    // same name if a change forgot the ones on their way.
    BootstrapHosts hosts(recorder());
    hosts.literalOf(name, false, 0);
    for (int change = 1; change <= 5; ++change) {
        hosts.forget();
        QCOMPARE(hosts.literalOf(name, false, change * 1000), QString());
    }
    QCOMPARE(lookups.size(), 1);
    // What it finds at last was asked of a network gone since: dropped, and the next pass asks on
    // this one.
    QVERIFY(!hosts.resolved(name, lookups[0].round, addresses({"198.51.100.7"}), 6000));
    QCOMPARE(hosts.literalOf(name, false, 7000), QString());
    QCOMPARE(lookups.size(), 2);
    QVERIFY(hosts.resolved(name, lookups[1].round, addresses({"203.0.113.7"}), 8000));
    QCOMPARE(hosts.literalOf(name, false, 9000), QStringLiteral("203.0.113.7"));
}

QTEST_GUILESS_MAIN(TestBootstrapHosts)
#include "bootstraphosts_test.moc"
