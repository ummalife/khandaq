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

#include "src/model/air/airpushpreview.h"
#include "src/model/air/airwake.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMap>
#include <QtTest/QtTest>

#include <algorithm>

#ifndef KHANDAQ_WAKE_VECTORS
#error "KHANDAQ_WAKE_VECTORS names tools/wake/wake_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::Wake;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_WAKE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

qint64 number(const QJsonValue& value)
{
    return static_cast<qint64>(value.toDouble());
}

/** The facts of a contact in a schedule, as the client keeps them outside the plan. */
struct Held
{
    bool online = false;
    qint64 waiting = 0;
    qint64 call = 0;
    bool address = false;
    qint64 addressAt = 0;
    bool dead = false;
};

QVector<Plan::Facts> factsOf(const QMap<QString, Held>& contacts, qint64 nowMs)
{
    QVector<Plan::Facts> facts;
    for (auto it = contacts.cbegin(); it != contacts.cend(); ++it) {
        Plan::Facts fact;
        fact.key = it.key();
        fact.online = it->online;
        fact.waitingMs = it->waiting;
        fact.callMs = it->call;
        fact.usable = usable(it->address, it->addressAt, it->dead, nowMs);
        facts.append(fact);
    }
    return facts;
}

/**
 * The schedule as the reference runs it (build_wake_vectors.py, run): events at their time, then a check, then the
 * next check when the plan says or at the next event; every wake takes the next answer at once.
 */
QJsonArray runSchedule(const QJsonObject& schedule)
{
    const qint64 startMs = number(schedule.value(QStringLiteral("startMs")));
    const qint64 endMs = number(schedule.value(QStringLiteral("endMs")));
    const QJsonObject start = schedule.value(QStringLiteral("start")).toObject();
    QMap<QString, Held> contacts;
    Plan plan;
    plan.setNodeOnline(start.value(QStringLiteral("node")).toBool());
    const QJsonObject startContacts = start.value(QStringLiteral("contacts")).toObject();
    for (auto it = startContacts.constBegin(); it != startContacts.constEnd(); ++it) {
        const QJsonObject state = it.value().toObject();
        Held held;
        held.online = state.value(QStringLiteral("online")).toBool(false);
        held.waiting = number(state.value(QStringLiteral("waiting")));
        held.call = number(state.value(QStringLiteral("call")));
        held.address = state.value(QStringLiteral("address")).toBool(true);
        held.addressAt = state.contains(QStringLiteral("addressAt")) ? number(state.value(QStringLiteral("addressAt")))
                                                                      : startMs;
        held.dead = state.value(QStringLiteral("dead")).toBool(false);
        contacts.insert(it.key(), held);
    }
    QVector<QJsonObject> events;
    for (const QJsonValue& event : schedule.value(QStringLiteral("events")).toArray()) {
        events.append(event.toObject());
    }
    std::stable_sort(events.begin(), events.end(), [](const QJsonObject& a, const QJsonObject& b) {
        return number(a.value(QStringLiteral("t"))) < number(b.value(QStringLiteral("t")));
    });
    QJsonArray answers = schedule.value(QStringLiteral("answers")).toArray();
    QJsonArray wakes;
    qint64 now = startMs;
    int at = 0;
    while (true) {
        QStringList rings;
        while (at < events.size() && number(events.at(at).value(QStringLiteral("t"))) == now) {
            const QJsonObject event = events.at(at++);
            if (event.value(QStringLiteral("ring")).toBool()) {
                rings.append(event.value(QStringLiteral("contact")).toString());
            }
            if (event.contains(QStringLiteral("restart"))) {
                plan = Plan();
                plan.setNodeOnline(false);
                continue;
            }
            if (event.contains(QStringLiteral("node"))) {
                plan.setNodeOnline(event.value(QStringLiteral("node")).toBool());
                continue;
            }
            const QString key = event.value(QStringLiteral("contact")).toString();
            Held& held = contacts[key];
            if (event.contains(QStringLiteral("online"))) {
                held.online = event.value(QStringLiteral("online")).toBool();
            }
            if (event.contains(QStringLiteral("waiting"))) {
                held.waiting = number(event.value(QStringLiteral("waiting")));
            }
            if (event.contains(QStringLiteral("call"))) {
                held.call = number(event.value(QStringLiteral("call")));
            }
            if (event.contains(QStringLiteral("address"))) {
                if (event.value(QStringLiteral("address")).toBool()) {
                    held.address = true;
                    held.addressAt = now;
                    held.dead = false;
                    plan.addressChanged(key);
                } else {
                    held = Held();
                    plan.forget(key);
                }
            }
        }
        while (true) {
            const QString key = plan.next(now, factsOf(contacts, now));
            if (key.isEmpty()) {
                break;
            }
            if (answers.isEmpty()) {
                return QJsonArray{QStringLiteral("out of answers")};
            }
            const Meaning meaning = meaningOf(answers.takeAt(0).toInt());
            wakes.append(QJsonArray{static_cast<double>(now), key, meaningCode(meaning)});
            if (meaning == Meaning::Dead) {
                contacts[key].dead = true;
            }
            plan.answered(key, meaning, now);
        }
        // W10: a call that started wakes once, outside the plan, after the plan's wakes of the moment, as
        // WakeService::wakeForCall does; one that cannot go then is dropped.
        for (const QString& key : rings) {
            const QVector<Plan::Facts> facts = factsOf(contacts, now);
            const auto fact = std::find_if(facts.cbegin(), facts.cend(),
                                           [&key](const Plan::Facts& f) { return f.key == key; });
            if (fact == facts.cend() || !plan.mayWakeOutsideThePlan(*fact, now)) {
                continue;
            }
            if (answers.isEmpty()) {
                return QJsonArray{QStringLiteral("out of answers")};
            }
            plan.beginWakeOutsideThePlan(key);
            const Meaning meaning = meaningOf(answers.takeAt(0).toInt());
            wakes.append(QJsonArray{static_cast<double>(now), key, meaningCode(meaning)});
            if (meaning == Meaning::Dead) {
                contacts[key].dead = true;
            }
            plan.answered(key, meaning, now);
        }
        qint64 next = plan.nextCheckMs(now, factsOf(contacts, now));
        if (at < events.size()) {
            const qint64 event = number(events.at(at).value(QStringLiteral("t")));
            next = next < 0 ? event : std::min(next, event);
        }
        if (next < 0 || next > endMs) {
            break;
        }
        now = next;
    }
    return wakes;
}
} // namespace

class TestAirWake : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theConstantsAreThoseOfTheContract();
    void eachAddressIsReadOrRefusedAsTheVectorsSay();
    void eachRequestIsTheBodyAndTheSignatureOfTheVectors();
    void eachAnswerMeansWhatTheVectorsSay();
    void eachScheduleWakesWhenTheVectorsSay();
    void aContactInFlightIsNotWokenTwice();
    void aSlotInsideTheWindowOfTheLastWakeIsUsedWithoutOne();
    void theBackoffDoublesToTwoHours();
    void noAnswerWaitsOneMinuteDoublingToTwoHours();
    void theBodyCarriesAPreviewWithItsEventIdOrNone();
    void aWakeOutsideThePlanMovesNoSlotButKeepsTheWaits();
    void theNextCheckWaitsForWhatHoldsAWake();
    void ourPacket190Of04SaysWeWakeRouteAddresses();
    void aConnectionThatStartsSendsOur190Of04First();

private:
    QJsonObject all;
};

void TestAirWake::initTestCase()
{
    all = vectors();
    QVERIFY2(!all.isEmpty(), KHANDAQ_WAKE_VECTORS);
}

void TestAirWake::theConstantsAreThoseOfTheContract()
{
    QCOMPARE(all.value(QStringLiteral("relay")).toString(), QString::fromLatin1(relayBase));
    QCOMPARE(all.value(QStringLiteral("maxBytes")).toInt(), maxAddressBytes);
    const QJsonArray slotList = all.value(QStringLiteral("slotsMs")).toArray();
    QCOMPARE(static_cast<size_t>(slotList.size()), slotsMs.size());
    for (int i = 0; i < slotList.size(); ++i) {
        QCOMPARE(number(slotList.at(i)), slotsMs[static_cast<size_t>(i)]);
    }
    QCOMPARE(number(all.value(QStringLiteral("coalesceMs"))), coalesceMs);
    QCOMPARE(number(all.value(QStringLiteral("retryMs"))), retryMs);
    QCOMPARE(number(all.value(QStringLiteral("backoffFirstMs"))), backoffFirstMs);
    QCOMPARE(number(all.value(QStringLiteral("backoffMaxMs"))), backoffMaxMs);
    QCOMPARE(number(all.value(QStringLiteral("addressDays"))), addressDays);
    QCOMPARE(number(all.value(QStringLiteral("callTtlS"))), qint64{callTtlSeconds});
}

void TestAirWake::eachAddressIsReadOrRefusedAsTheVectorsSay()
{
    const QJsonArray cases = all.value(QStringLiteral("addresses")).toArray();
    QVERIFY(cases.size() > 40);
    for (const QJsonValue& value : cases) {
        const QJsonObject entry = value.toObject();
        const QString says = entry.value(QStringLiteral("says")).toString();
        const QByteArray bytes = entry.contains(QStringLiteral("hex"))
                                     ? QByteArray::fromHex(entry.value(QStringLiteral("hex")).toString().toLatin1())
                                     : entry.value(QStringLiteral("text")).toString().toUtf8();
        Refusal why = Refusal::Cap;
        Address address;
        const bool accepted = read(bytes, &address, &why);
        if (entry.contains(QStringLiteral("refused"))) {
            QVERIFY2(!accepted, qPrintable(says));
            QCOMPARE(refusalCode(why), entry.value(QStringLiteral("refused")).toString());
        } else {
            QVERIFY2(accepted, qPrintable(says + QStringLiteral(": ") + refusalCode(why)));
            QCOMPARE(why, Refusal::None);
            const QJsonObject expected = entry.value(QStringLiteral("address")).toObject();
            QCOMPARE(address.route, expected.value(QStringLiteral("kind")).toString() == QLatin1String("route"));
            QCOMPARE(address.id, expected.value(QStringLiteral("id")).toString());
            QCOMPARE(address.cap, expected.value(QStringLiteral("cap")).toString());
        }
    }
}

void TestAirWake::eachRequestIsTheBodyAndTheSignatureOfTheVectors()
{
    const QByteArray secret = all.value(QStringLiteral("testSecret")).toString().toUtf8();
    const QJsonArray cases = all.value(QStringLiteral("requests")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject entry = value.toObject();
        Address address;
        QVERIFY(read(entry.value(QStringLiteral("text")).toString().toUtf8(), &address));
        const QString sender = entry.value(QStringLiteral("sender")).toString();
        // A call's wake carries its preview and its lifetime (W10, section 4).
        Preview extra;
        extra.sealed = entry.value(QStringLiteral("preview")).toString();
        extra.pid = entry.value(QStringLiteral("pid")).toString();
        extra.ttl = entry.value(QStringLiteral("ttl")).toInt();
        QCOMPARE(QString::fromUtf8(body(address, sender, extra)), entry.value(QStringLiteral("body")).toString());
        const qint64 ts = number(entry.value(QStringLiteral("ts")));
        QCOMPARE(QStringLiteral("Bearer ") + QString::fromLatin1(signature(secret, address, sender, ts)),
                 entry.value(QStringLiteral("authorization")).toString());
        QCOMPARE(QString::fromLatin1(relayBase) + QString::fromLatin1(wakePath),
                 entry.value(QStringLiteral("url")).toString());
    }
}

void TestAirWake::eachAnswerMeansWhatTheVectorsSay()
{
    const QJsonArray cases = all.value(QStringLiteral("answers")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject entry = value.toObject();
        QCOMPARE(meaningCode(meaningOf(entry.value(QStringLiteral("status")).toInt())),
                 entry.value(QStringLiteral("means")).toString());
    }
}

void TestAirWake::eachScheduleWakesWhenTheVectorsSay()
{
    const QJsonArray cases = all.value(QStringLiteral("schedules")).toArray();
    QVERIFY(cases.size() > 20);
    for (const QJsonValue& value : cases) {
        const QJsonObject schedule = value.toObject();
        const QJsonArray made = runSchedule(schedule);
        const QJsonArray expected = schedule.value(QStringLiteral("wakes")).toArray();
        QVERIFY2(made == expected,
                 qPrintable(schedule.value(QStringLiteral("says")).toString() + QStringLiteral("\nmade ")
                            + QString::fromUtf8(QJsonDocument(made).toJson(QJsonDocument::Compact))
                            + QStringLiteral("\nwant ")
                            + QString::fromUtf8(QJsonDocument(expected).toJson(QJsonDocument::Compact))));
    }
}

void TestAirWake::aContactInFlightIsNotWokenTwice()
{
    Plan plan;
    plan.setNodeOnline(true);
    const qint64 now = 1765700000000;
    Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.waitingMs = now;
    fact.usable = true;
    QCOMPARE(plan.next(now, {fact}), QStringLiteral("A"));
    QVERIFY(plan.inFlight(QStringLiteral("A")));
    // Its answer has not come: neither now nor at the next slot, and no timer runs for it.
    QVERIFY(plan.next(now + 50000, {fact}).isEmpty());
    QCOMPARE(plan.nextCheckMs(now, {fact}), qint64{-1});
    plan.answered(QStringLiteral("A"), Meaning::Through, now + 1000);
    QVERIFY(!plan.inFlight(QStringLiteral("A")));
    QCOMPARE(plan.nextCheckMs(now + 1000, {fact}), now + 45000);
    // An answer for a contact the plan does not know changes nothing.
    plan.answered(QStringLiteral("nobody"), Meaning::Through, now);
}

void TestAirWake::aSlotInsideTheWindowOfTheLastWakeIsUsedWithoutOne()
{
    Plan plan;
    plan.setNodeOnline(true);
    const qint64 now = 1765700000000;
    Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.waitingMs = now;
    fact.usable = true;
    QCOMPARE(plan.next(now, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::Through, now);
    // A newer message 10 s later starts the slots again, inside the 45 s of the wake that went.
    fact.waitingMs = now + 10000;
    QVERIFY(plan.next(now + 10000, {fact}).isEmpty());
    QCOMPARE(plan.nextCheckMs(now + 10000, {fact}), now + 55000);
    QCOMPARE(plan.next(now + 55000, {fact}), QStringLiteral("A"));
}

void TestAirWake::theBackoffDoublesToTwoHours()
{
    QCOMPARE(backoffMs(0), backoffFirstMs);
    QCOMPARE(backoffMs(1), qint64{60000});
    QCOMPARE(backoffMs(2), qint64{120000});
    QCOMPARE(backoffMs(7), qint64{3840000});
    QCOMPARE(backoffMs(8), backoffMaxMs);
    QCOMPARE(backoffMs(1000), backoffMaxMs);
}

void TestAirWake::theBodyCarriesAPreviewWithItsEventIdOrNone()
{
    // docs/PUSH_PREVIEWS.md, "The wake request": preview and pid after the address's fields, both or neither.
    Address address;
    address.route = true;
    address.id = QStringLiteral("0123456789abcdef0123456789abcdef");
    address.cap = QStringLiteral("Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0");
    const QString sender = QStringLiteral("7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334");
    Preview preview;
    preview.sealed = QStringLiteral("AQABAgMEBQYHCAkKC0cuZhE-761wu62F31Cw");
    preview.pid = QStringLiteral("f7c7d2c8db7e2f187cad5b14889dfd07");
    QCOMPARE(body(address, sender, preview),
             QByteArray("{\"r\":\"0123456789abcdef0123456789abcdef\",\"sender\":\"7E5A6B1C2D3E4F50617283940A1B2C3D4E5F6071"
                        "8293A4B5C6D7E8F901122334\",\"cap\":\"Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0\",\"preview\":\""
                        "AQABAgMEBQYHCAkKC0cuZhE-761wu62F31Cw\",\"pid\":\"f7c7d2c8db7e2f187cad5b14889dfd07\"}"));
    Preview half = preview;
    half.pid.clear();
    QCOMPARE(body(address, sender, half), body(address, sender));
    QVERIFY(!body(address, sender).contains("preview"));
}

void TestAirWake::aWakeOutsideThePlanMovesNoSlotButKeepsTheWaits()
{
    Plan plan;
    plan.setNodeOnline(true);
    const qint64 now = 1765700000000;
    Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.waitingMs = now;
    fact.usable = true;
    QCOMPARE(plan.next(now, {fact}), QStringLiteral("A"));
    QVERIFY(!plan.mayWakeOutsideThePlan(fact, now));
    plan.answered(QStringLiteral("A"), Meaning::Through, now);
    // A reaction at 50 s: it goes, and its answer leaves the 45 s slot due.
    QVERIFY(plan.mayWakeOutsideThePlan(fact, now + 50000));
    plan.beginWakeOutsideThePlan(QStringLiteral("A"));
    QVERIFY(plan.inFlight(QStringLiteral("A")));
    QVERIFY(plan.next(now + 50000, {fact}).isEmpty());
    plan.answered(QStringLiteral("A"), Meaning::Used, now + 50000);
    QCOMPARE(plan.next(now + 50000, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::Through, now + 50000);
    // No answer to a wake outside the plan holds the address as any (W7).
    plan.beginWakeOutsideThePlan(QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::None, now + 60000);
    QVERIFY(!plan.mayWakeOutsideThePlan(fact, now + 119999));
    QVERIFY(plan.mayWakeOutsideThePlan(fact, now + 120000));
    // Nor while our node is offline, nor to an address that cannot be used.
    plan.setNodeOnline(false);
    QVERIFY(!plan.mayWakeOutsideThePlan(fact, now + 120000));
    plan.setNodeOnline(true);
    fact.usable = false;
    QVERIFY(!plan.mayWakeOutsideThePlan(fact, now + 120000));
}

void TestAirWake::noAnswerWaitsOneMinuteDoublingToTwoHours()
{
    // W7: a relay out of reach for hours is asked ever less often, at least every 2 h; the schedules hold the rest.
    QCOMPARE(missMs(1), retryMs);
    QCOMPARE(missMs(2), qint64{120000});
    QCOMPARE(missMs(7), qint64{3840000});
    QCOMPARE(missMs(8), backoffMaxMs);
    QCOMPARE(missMs(1000), backoffMaxMs);

    Plan plan;
    plan.setNodeOnline(true);
    const qint64 now = 1765700000000;
    Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.waitingMs = now;
    fact.usable = true;
    QCOMPARE(plan.next(now, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::None, now);
    QCOMPARE(plan.nextCheckMs(now, {fact}), now + 60000);
    // A new message waits for it too: the wait is the address's, as 429's.
    fact.waitingMs = now + 30000;
    QVERIFY(plan.next(now + 30000, {fact}).isEmpty());
    QCOMPARE(plan.next(now + 60000, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::None, now + 60000);
    QCOMPARE(plan.nextCheckMs(now + 60000, {fact}), now + 180000);
    // A new packet 181 ends it, and the count with it.
    plan.addressChanged(QStringLiteral("A"));
    QCOMPARE(plan.next(now + 70000, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::None, now + 70000);
    QCOMPARE(plan.nextCheckMs(now + 70000, {fact}), now + 130000);
}

void TestAirWake::theNextCheckWaitsForWhatHoldsAWake()
{
    // A service sleeps until the plan's next check: never sooner than a backoff, a retry or a refused signature lets
    // a wake go, or its timer would spin while they hold.
    Plan plan;
    plan.setNodeOnline(true);
    const qint64 now = 1765700000000;
    Plan::Facts fact;
    fact.key = QStringLiteral("A");
    fact.waitingMs = now;
    fact.usable = true;
    QCOMPARE(plan.next(now, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::AddressBackoff, now);
    QCOMPARE(plan.nextCheckMs(now, {fact}), now + 60000);
    QVERIFY(plan.next(now + 59999, {fact}).isEmpty());
    QCOMPARE(plan.next(now + 60000, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::None, now + 60000);
    QCOMPARE(plan.nextCheckMs(now + 60000, {fact}), now + 120000);
    QCOMPARE(plan.next(now + 120000, {fact}), QStringLiteral("A"));
    plan.answered(QStringLiteral("A"), Meaning::ProfileBackoff, now + 120000);
    QCOMPARE(plan.profileBlockedUntil(), now + 180000);
    QCOMPARE(plan.nextCheckMs(now + 120000, {fact}), now + 180000);
    // Nothing is due while our node is offline, or when nothing waits: no timer at all.
    plan.setNodeOnline(false);
    QCOMPARE(plan.nextCheckMs(now + 120000, {fact}), qint64{-1});
    plan.setNodeOnline(true);
    fact.waitingMs = 0;
    QCOMPARE(plan.nextCheckMs(now + 120000, {fact}), qint64{-1});
}

/**
 * KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P1, P2): the desktop's 190/04 is the one the vectors read as waking a route
 * address, and the phones' (their own packet, the first case of routeAbility) byte for byte.
 */
void TestAirWake::ourPacket190Of04SaysWeWakeRouteAddresses()
{
    const QByteArray packet = Air::PushPreview::routeAbilityPacket();
    QCOMPARE(packet.toHex().toUpper(), QByteArray("BE040101"));
    int matched = 0;
    for (const QJsonValue& value : all.value(QStringLiteral("routeAbility")).toArray()) {
        const QJsonObject item = value.toObject();
        if (QByteArray::fromHex(item.value(QStringLiteral("packet")).toString().toLatin1()) == packet) {
            QCOMPARE(item.value(QStringLiteral("wakesRoute")).toBool(), true);
            ++matched;
        }
    }
    QCOMPARE(matched, 1);
}

/** KHANDAQ (SEC-05, R2; docs/WAKE.md 2.1 P2): where it goes: first of the packets of a connection that starts. */
void TestAirWake::aConnectionThatStartsSendsOur190Of04First()
{
    QFile file(QStringLiteral(KHANDAQ_REPOSITORY "/khandaq-desktop/src/core/core.cpp"));
    QVERIFY(file.open(QIODevice::ReadOnly));
    const QString core = QString::fromUtf8(file.readAll()).simplified();
    QVERIFY(core.contains(QStringLiteral(
        "if (core->ownIdConnections.changed(friendPk.getByteArray(), status != TOX_CONNECTION_NONE)) { "
        "core->sendRouteAbility(friendId); core->sendOwnId(friendId); }")));
    QVERIFY(core.contains(QStringLiteral(
        "sendFriendLosslessPacket(friendId, Air::PushPreview::routeAbilityPacket())")));
}

QTEST_GUILESS_MAIN(TestAirWake)
#include "airwake_test.moc"
