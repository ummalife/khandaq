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

#include "src/net/wakeservice.h"

#include "src/net/wakerelay.h"
#include "test/net/wakeserver.h"

#include <QElapsedTimer>
#include <QSignalSpy>
#include <QStringList>
#include <QtTest/QtTest>

#include <memory>

namespace {
const QString routeId = QStringLiteral("0123456789abcdef0123456789abcdef");
const QString capability = QStringLiteral("Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0");
const QByteArray secret("khandaq wake test secret");
const qint64 epoch = 1765700000000;
/** A contact's key as the service is given it: their public key. */
const QString contactKey = QStringLiteral("B1B2B3B4B5B6B7B8B9BABBBCBDBEBFC0C1C2C3C4C5C6C7C8C9CACBCCCDCECFD0");

/** What the service logs during a test, to look for what must never be there. */
QStringList logged;
QtMessageHandler previousHandler = nullptr;

void keep(QtMsgType type, const QMessageLogContext& context, const QString& message)
{
    logged.append(message);
    if (previousHandler) {
        previousHandler(type, context, message);
    }
}

/** A profile of the test: its contacts' facts, by key, and a clock that runs from epoch at the real pace. */
struct Profile
{
    QHash<QString, Air::Wake::Plan::Facts> facts;
    QElapsedTimer clock;

    Profile()
    {
        clock.start();
    }

    qint64 now() const
    {
        return epoch + clock.elapsed();
    }

    WakeService::Source source()
    {
        WakeService::Source made;
        made.facts = [this](qint64) { return facts.values().toVector(); };
        made.address = [](const QString&, Air::Wake::Address* out) {
            out->route = true;
            out->id = routeId;
            out->cap = capability;
            return true;
        };
        made.sender = [] { return QStringLiteral("7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334"); };
        made.nowMs = [this] { return now(); };
        return made;
    }

    void waits(const QString& key)
    {
        Air::Wake::Plan::Facts fact;
        fact.key = key;
        fact.waitingMs = now();
        fact.usable = true;
        facts.insert(key, fact);
    }
};

std::unique_ptr<WakeRelay> relayTo(WakeServer& server)
{
    WakeRelay::Setup setup;
    setup.url = server.url(QStringLiteral("/wake"));
    setup.secret = secret;
    setup.proxy = [] { return QNetworkProxy(QNetworkProxy::NoProxy); };
    setup.unixSeconds = [] { return qint64{1765700000}; };
    return std::unique_ptr<WakeRelay>(new WakeRelay(setup));
}
} // namespace

class TestWakeService : public QObject
{
    Q_OBJECT

private slots:
    void init();
    void cleanup();
    void aContactWhoWaitsIsWokenOnceAndTheNextSlotIsArmed();
    void nobodyIsWokenWhileOurNodeIsOfflineOrTheyAreOnline();
    void twoContactsDueGoASecondApart();
    void aRouteTheRelayDoesNotKnowIsDead();
    void aRefusedSignatureHoldsEveryWakeAndKillsNoAddress();
    void theLogNamesNothingOfAWake();
    void aWakeOfThePlanCarriesThePreviewOfItsContact();
    void aWakeOutsideThePlanGoesOnceAndNeverToSomeoneOnlineOrWithoutAnAddress();
    void aCallsWakeGoesToSomeoneOnlineOnceAndKeepsTheWaits();
};

void TestWakeService::init()
{
    logged.clear();
    previousHandler = qInstallMessageHandler(keep);
}

void TestWakeService::cleanup()
{
    qInstallMessageHandler(previousHandler);
}

void TestWakeService::aContactWhoWaitsIsWokenOnceAndTheNextSlotIsArmed()
{
    WakeServer server;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    QSignalSpy went(&service, &WakeService::wakeWent);
    profile.waits(QStringLiteral("A"));
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(went.size(), 1, 5000);
    QCOMPARE(went.first().first().toString(), QStringLiteral("A"));
    QCOMPARE(server.requests.size(), 1);
    // The next is the 45 s slot, and nothing goes before it.
    QTRY_VERIFY_WITH_TIMEOUT(service.armedForMs() >= profile.facts.value(QStringLiteral("A")).waitingMs + 45000,
                             3000);
    QTest::qWait(1500);
    QCOMPARE(server.requests.size(), 1);
}

void TestWakeService::nobodyIsWokenWhileOurNodeIsOfflineOrTheyAreOnline()
{
    WakeServer server;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    profile.waits(QStringLiteral("A"));
    service.poke();
    QTest::qWait(500);
    QCOMPARE(server.requests.size(), 0);
    QCOMPARE(service.armedForMs(), qint64{-1});

    profile.facts[QStringLiteral("A")].online = true;
    service.setNodeOnline(true);
    QTest::qWait(500);
    QCOMPARE(server.requests.size(), 0);
    QCOMPARE(service.armedForMs(), qint64{-1});

    // They go offline: the wake goes.
    profile.facts[QStringLiteral("A")].online = false;
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
}

void TestWakeService::twoContactsDueGoASecondApart()
{
    WakeServer server;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    QSignalSpy went(&service, &WakeService::wakeWent);
    profile.waits(QStringLiteral("A"));
    profile.waits(QStringLiteral("B"));
    QElapsedTimer clock;
    clock.start();
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(went.size(), 1, 5000);
    const qint64 first = clock.elapsed();
    QTRY_COMPARE_WITH_TIMEOUT(went.size(), 2, 5000);
    QVERIFY2(clock.elapsed() - first >= 900, qPrintable(QString::number(clock.elapsed() - first)));
    QCOMPARE(server.requests.size(), 2);
}

void TestWakeService::aRouteTheRelayDoesNotKnowIsDead()
{
    WakeServer server;
    server.status = 404;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    QSignalSpy dead(&service, &WakeService::addressDead);
    profile.waits(QStringLiteral("A"));
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(dead.size(), 1, 5000);
    QCOMPARE(dead.first().first().toString(), QStringLiteral("A"));
}

void TestWakeService::aRefusedSignatureHoldsEveryWakeAndKillsNoAddress()
{
    WakeServer server;
    server.status = 401;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    QSignalSpy dead(&service, &WakeService::addressDead);
    profile.waits(QStringLiteral("A"));
    profile.waits(QStringLiteral("B"));
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
    // B waited for its second; the refusal came first, and now holds it for a minute.
    QTest::qWait(2000);
    QCOMPARE(server.requests.size(), 1);
    QCOMPARE(dead.size(), 0);
    QVERIFY(service.armedForMs() >= profile.now() + 55000);
    const QStringList refusals = logged.filter(QStringLiteral("refused our signature"));
    QCOMPARE(refusals.size(), 1);
}

void TestWakeService::theLogNamesNothingOfAWake()
{
    for (const int status : {200, 401, 404, 429, 500}) {
        WakeServer server;
        server.status = status;
        Profile profile;
        WakeService service(profile.source(), relayTo(server));
        service.setNodeOnline(true);
        profile.waits(contactKey);
        service.poke();
        QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
        QTest::qWait(200);
    }
    QVERIFY(!logged.isEmpty());
    for (const QString& line : logged) {
        for (const QString& never : {routeId, capability, contactKey, QString::fromLatin1(secret),
                                     QStringLiteral("Bearer"), QStringLiteral("7E5A6B1C2D3E4F50"),
                                     QStringLiteral("push.khandaq.org")}) {
            QVERIFY2(!line.contains(never, Qt::CaseInsensitive), qPrintable(line));
        }
    }
}

void TestWakeService::aWakeOfThePlanCarriesThePreviewOfItsContact()
{
    WakeServer server;
    Profile profile;
    WakeService::Source source = profile.source();
    QStringList asked;
    source.preview = [&asked](const QString& key) {
        asked.append(key);
        Air::Wake::Preview preview;
        preview.sealed = QStringLiteral("AQABAgMEBQYHCAkKC0cuZhE-761wu62F31Cw");
        preview.pid = QStringLiteral("f7c7d2c8db7e2f187cad5b14889dfd07");
        return preview;
    };
    WakeService service(source, relayTo(server));
    service.setNodeOnline(true);
    profile.waits(QStringLiteral("A"));
    service.poke();
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
    QCOMPARE(asked, QStringList{QStringLiteral("A")});
    QVERIFY(server.requests.first().body.endsWith(
        ",\"preview\":\"AQABAgMEBQYHCAkKC0cuZhE-761wu62F31Cw\",\"pid\":\"f7c7d2c8db7e2f187cad5b14889dfd07\"}"));
    // Neither the preview nor its id reaches the log.
    for (const QString& line : logged) {
        QVERIFY2(!line.contains(QStringLiteral("AQABAgME")) && !line.contains(QStringLiteral("f7c7d2c8")), qPrintable(line));
    }
}

void TestWakeService::aWakeOutsideThePlanGoesOnceAndNeverToSomeoneOnlineOrWithoutAnAddress()
{
    WakeServer server;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    // Nothing of theirs waits: no wake of the plan. A reaction wakes them once, with its own preview.
    for (const char* key : {"A", "B"}) {
        Air::Wake::Plan::Facts fact;
        fact.key = QLatin1String(key);
        fact.usable = true;
        profile.facts.insert(fact.key, fact);
    }
    profile.facts[QStringLiteral("B")].online = true;
    int made = 0;
    service.wakeOnce(QStringLiteral("A"), [&made] {
        ++made;
        Air::Wake::Preview preview;
        preview.sealed = QStringLiteral("AQ");
        preview.pid = QStringLiteral("0123456789abcdef0123456789abcdef");
        return preview;
    });
    service.wakeOnce(QStringLiteral("B"), [&made] {
        ++made;
        return Air::Wake::Preview();
    });
    service.wakeOnce(QStringLiteral("C"), [&made] {
        ++made;
        return Air::Wake::Preview();
    });
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
    QVERIFY(server.requests.first().body.endsWith(
        ",\"preview\":\"AQ\",\"pid\":\"0123456789abcdef0123456789abcdef\"}"));
    QTest::qWait(2500);
    QCOMPARE(server.requests.size(), 1);
    QCOMPARE(made, 1);
    // B online and C without an address went nowhere; nothing of the plan went either.
    QCOMPARE(service.armedForMs(), qint64{-1});
}

void TestWakeService::aCallsWakeGoesToSomeoneOnlineOnceAndKeepsTheWaits()
{
    // KHANDAQ (NOT-03, docs/WAKE.md W10): their being online does not hold a call's wake; W3 and W7 do.
    WakeServer server;
    Profile profile;
    WakeService service(profile.source(), relayTo(server));
    service.setNodeOnline(true);
    Air::Wake::Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.usable = true;
    fact.online = true;
    profile.facts.insert(fact.key, fact);
    int made = 0;
    const auto call = [&made] {
        ++made;
        Air::Wake::Preview preview;
        preview.sealed = QStringLiteral("AQ");
        preview.pid = QStringLiteral("fedcba9876543210fedcba9876543210");
        preview.ttl = Air::Wake::callTtlSeconds;
        return preview;
    };
    service.wakeForCall(QStringLiteral("A"), call);
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 1, 5000);
    // The preview, then the hour the push services keep it (WAKE.md section 4).
    QVERIFY(server.requests.first().body.endsWith(
        ",\"preview\":\"AQ\",\"pid\":\"fedcba9876543210fedcba9876543210\",\"ttl\":3600}"));
    // Nothing waits for them: no slot follows.
    QTest::qWait(1500);
    QCOMPARE(server.requests.size(), 1);
    QCOMPARE(service.armedForMs(), qint64{-1});
    // A 429 holds the address a minute: a call meanwhile wakes nobody.
    server.status = 429;
    service.wakeForCall(QStringLiteral("A"), call);
    QTRY_COMPARE_WITH_TIMEOUT(server.requests.size(), 2, 5000);
    QTest::qWait(1500);
    service.wakeForCall(QStringLiteral("A"), call);
    QTest::qWait(1500);
    QCOMPARE(made, 2);
    // Our node offline: nobody either.
    service.setNodeOnline(false);
    server.status = 200;
    profile.facts[QStringLiteral("B")] = fact;
    profile.facts[QStringLiteral("B")].key = QStringLiteral("B");
    service.wakeForCall(QStringLiteral("B"), call);
    QTest::qWait(1500);
    QCOMPARE(made, 2);
}

QTEST_GUILESS_MAIN(TestWakeService)
#include "wakeservice_test.moc"
