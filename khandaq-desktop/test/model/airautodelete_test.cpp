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

// KHANDAQ (task 31, docs/AUTO-DELETE.md): the rules of auto-delete against every case of
// tools/auto-delete/auto_delete_vectors.json, read where the repository keeps it.

#include "src/model/air/airautodelete.h"

#include <QFile>
#include <QHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

namespace AD = Air::AutoDelete;

class TestAirAutoDelete : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theConstantsAreTheContracts();
    void aPeriodIsTakenAndNamed();
    void eachPacketIsBuiltAndReadByteForByte();
    void aReaderDropsWhatTheContractDrops();
    void whoHasATimer();
    void aPacket165ThatComes();
    void aChangeMadeHere();
    void twoDevicesSettleOnOneTimer();
    void whenAMessageGoes();
    void aDeviceKeepsTheNewestChanges();
    void theAuthorsEndIsFinal();
    void theEndsSentAgainToAMemberWhoJoins();
    void theEndsOfPrivateMessagesAsTheVectorsSay();
    void aRelayedEndAsTheVectorsSay();
    void theTimeLeftUnderTheMenu();
    void servesAndBackups();
    void theDefaultOfAChatThatBegins();

private:
    QJsonArray family(const char* name) const;
    QJsonObject constants;
    QJsonObject cases;
};

namespace {
QByteArray unhex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

QString hex(const QByteArray& bytes)
{
    return QString::fromLatin1(bytes.toHex().toUpper());
}

qint64 number(const QJsonValue& value)
{
    return static_cast<qint64>(value.toDouble());
}

bool flag(const QJsonObject& object, const char* key, bool otherwise)
{
    const QJsonValue value = object.value(QLatin1String(key));
    return value.isBool() ? value.toBool() : otherwise;
}

AD::Changer changerOf(const QJsonValue& value)
{
    if (value.isNull() || value.isUndefined()) {
        return AD::Changer::Nobody;
    }
    return value.toString() == QStringLiteral("me") ? AD::Changer::Me : AD::Changer::Them;
}

AD::Timer timerOf(const QJsonObject& object)
{
    AD::Timer timer;
    timer.period = number(object.value(QStringLiteral("period")));
    timer.version = number(object.value(QStringLiteral("version")));
    timer.changer = changerOf(object.value(QStringLiteral("changer")));
    timer.atMs = number(object.value(QStringLiteral("at")));
    timer.byDefault = flag(object, "default", false);
    return timer;
}

AD::Line lineOf(const QJsonValue& value)
{
    return value.isString() ? AD::lineNamed(value.toString()) : AD::Line::None;
}

AD::Confirmed confirmedOf(const QJsonValue& value)
{
    if (!value.isBool()) {
        return AD::Confirmed::Unsaid;
    }
    return value.toBool() ? AD::Confirmed::Yes : AD::Confirmed::No;
}

AD::Name nameOf(const QJsonObject& object)
{
    AD::Name made;
    const QString unit = object.value(QStringLiteral("unit")).toString();
    for (const AD::Unit candidate : {AD::Unit::Off, AD::Unit::Minute, AD::Unit::Hour, AD::Unit::Day,
                                     AD::Unit::Week, AD::Unit::Month, AD::Unit::Year}) {
        if (AD::unitKey(candidate) == unit) {
            made.unit = candidate;
        }
    }
    made.count = number(object.value(QStringLiteral("count")));
    return made;
}

QString describe(const AD::Timer& timer)
{
    return QStringLiteral("%1/%2/%3/%4/%5")
        .arg(timer.period)
        .arg(timer.version)
        .arg(static_cast<int>(timer.changer))
        .arg(timer.atMs)
        .arg(timer.byDefault);
}

QVector<qint64> numbers(const QJsonArray& array)
{
    QVector<qint64> made;
    for (const QJsonValue& value : array) {
        made.append(number(value));
    }
    return made;
}

/** Two devices of one chat, A with the lower key, as the reference runs them. */
struct Pair
{
    QHash<QString, AD::Timer> held;
    QHash<QString, QStringList> lines;
    QHash<QString, AD::Confirmed> confirmed;
    QHash<QString, QList<QByteArray>> wire;
    bool connected = true;

    Pair()
    {
        for (const QString& device : {QStringLiteral("A"), QStringLiteral("B")}) {
            held.insert(device, AD::Timer{});
            lines.insert(device, {});
            confirmed.insert(device, AD::Confirmed::Unsaid);
            wire.insert(device, {});
        }
    }

    static QString other(const QString& device)
    {
        return device == QStringLiteral("A") ? QStringLiteral("B") : QStringLiteral("A");
    }

    void step(const QJsonObject& step)
    {
        const QString who = step.value(QStringLiteral("who")).toString();
        const qint64 now = number(step.value(QStringLiteral("now")));
        const QString what = step.value(QStringLiteral("do")).toString();
        if (what == QStringLiteral("set")) {
            const AD::Outcome outcome = AD::set(held.value(who), number(step.value(QStringLiteral("period"))),
                                                now, flag(step, "default", false));
            held.insert(who, outcome.held);
            if (outcome.line != AD::Line::None) {
                lines[who].append(AD::lineKey(outcome.line));
                confirmed.insert(who, AD::Confirmed::No);
            }
            if (outcome.sends && connected) {
                wire[other(who)].append(AD::timerPacket(outcome.held));
            }
        } else if (what == QStringLiteral("deliver")) {
            if (wire.value(who).isEmpty()) {
                return;
            }
            const QByteArray packet = wire[who].takeFirst();
            const AD::Outcome outcome = AD::take(held.value(who), packet, who == QStringLiteral("A"));
            held.insert(who, outcome.held);
            if (outcome.line != AD::Line::None) {
                lines[who].append(AD::lineKey(outcome.line));
            }
            if (outcome.confirmed != AD::Confirmed::Unsaid) {
                confirmed.insert(who, outcome.confirmed);
            }
            if (outcome.sends) {
                wire[other(who)].append(AD::timerPacket(outcome.held));
            }
        } else if (what == QStringLiteral("forget")) {
            held.insert(who, AD::Timer{});
            confirmed.insert(who, AD::Confirmed::Unsaid);
        } else if (what == QStringLiteral("disconnect")) {
            connected = false;
            wire[QStringLiteral("A")].clear();
            wire[QStringLiteral("B")].clear();
        } else if (what == QStringLiteral("connect")) {
            connected = true;
            for (const QString& device : {QStringLiteral("A"), QStringLiteral("B")}) {
                if (held.value(device).version > 0) {
                    wire[other(device)].append(AD::timerPacket(held.value(device)));
                }
            }
        } else {
            QFAIL(qPrintable(QStringLiteral("an unknown step ") + what));
        }
    }
};
} // namespace

QJsonArray TestAirAutoDelete::family(const char* name) const
{
    return cases.value(QLatin1String(name)).toArray();
}

void TestAirAutoDelete::initTestCase()
{
    QFile file(QStringLiteral(KHANDAQ_AUTO_DELETE_VECTORS));
    QVERIFY2(file.open(QIODevice::ReadOnly), qPrintable(file.fileName()));
    const QJsonObject top = QJsonDocument::fromJson(file.readAll()).object();
    constants = top.value(QStringLiteral("constants")).toObject();
    cases = top.value(QStringLiteral("cases")).toObject();
    QVERIFY(!constants.isEmpty());
    QVERIFY(!cases.isEmpty());
}

void TestAirAutoDelete::theConstantsAreTheContracts()
{
    QCOMPARE(number(constants.value(QStringLiteral("minPeriod"))), AD::minPeriod);
    QCOMPARE(number(constants.value(QStringLiteral("maxPeriod"))), AD::maxPeriod);
    QCOMPARE(number(constants.value(QStringLiteral("hour"))), AD::hour);
    QCOMPARE(number(constants.value(QStringLiteral("day"))), AD::day);
    QCOMPARE(number(constants.value(QStringLiteral("week"))), AD::week);
    QCOMPARE(number(constants.value(QStringLiteral("month"))), AD::month);
    QCOMPARE(number(constants.value(QStringLiteral("year"))), AD::year);
    QCOMPARE(numbers(constants.value(QStringLiteral("offered")).toArray()), AD::offered());
    QCOMPARE(numbers(constants.value(QStringLiteral("other")).toArray()), AD::other());
    QCOMPARE(number(constants.value(QStringLiteral("serveMarginMs"))), AD::serveMarginMs);
    QCOMPARE(constants.value(QStringLiteral("keptChanges")).toInt(), AD::keptChanges);
    QCOMPARE(constants.value(QStringLiteral("resendMost")).toInt(), AD::resendMost);
    QCOMPARE(number(constants.value(QStringLiteral("resendWindowMs"))), AD::resendWindowMs);
    QCOMPARE(number(constants.value(QStringLiteral("unconfirmedAfterMs"))), AD::unconfirmedAfterMs);
    QCOMPARE(constants.value(QStringLiteral("personSettingId")).toInt(), AD::timerPacketId);
    QCOMPARE(constants.value(QStringLiteral("personTagId")).toInt(), AD::endPacketId);
    QCOMPARE(constants.value(QStringLiteral("kindPrivate")).toInt(), AD::kindPrivate);
    QCOMPARE(number(constants.value(QStringLiteral("privateBindMs"))), AD::privateBindMs);
    QCOMPARE(number(constants.value(QStringLiteral("relayWindowMs"))), AD::relayWindowMs);
    QCOMPARE(constants.value(QStringLiteral("groupTagId")).toInt(), AD::groupEndPacketId);
    QStringList lines;
    for (const AD::Line line : {AD::Line::OurSet, AD::Line::OurOff, AD::Line::OurDefault, AD::Line::TheirSet,
                                AD::Line::TheirOff, AD::Line::TheirDefault, AD::Line::OwnSet,
                                AD::Line::OwnOff, AD::Line::OwnDefault}) {
        lines.append(AD::lineKey(line));
    }
    QStringList want;
    for (const QJsonValue& value : constants.value(QStringLiteral("lines")).toArray()) {
        want.append(value.toString());
    }
    QCOMPARE(lines, want);
}

void TestAirAutoDelete::aPeriodIsTakenAndNamed()
{
    const QJsonArray all = family("periods");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const qint64 seconds = number(c.value(QStringLiteral("seconds")));
        const bool valid = c.value(QStringLiteral("valid")).toBool();
        QVERIFY2((seconds == 0 || AD::validPeriod(seconds)) == valid, qPrintable(QString::number(seconds)));
        if (valid) {
            QVERIFY2(AD::name(seconds) == nameOf(c.value(QStringLiteral("label")).toObject()),
                     qPrintable(QString::number(seconds)));
        }
    }
}

void TestAirAutoDelete::eachPacketIsBuiltAndReadByteForByte()
{
    const QJsonArray all = family("packets");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString id = c.value(QStringLiteral("id")).toString();
        const QJsonObject f = c.value(QStringLiteral("fields")).toObject();
        const QJsonObject r = c.value(QStringLiteral("read")).toObject();
        const QString want = c.value(QStringLiteral("hex")).toString();
        const QByteArray data = unhex(c.value(QStringLiteral("hex")));
        const QString kind = c.value(QStringLiteral("kind")).toString();
        if (kind == QStringLiteral("personSetting")) {
            const QByteArray built = AD::timerPacket(
                number(f.value(QStringLiteral("period"))), number(f.value(QStringLiteral("version"))),
                number(f.value(QStringLiteral("at"))), flag(f, "byReceiver", false), flag(f, "default", false));
            QVERIFY2(hex(built) == want, qPrintable(id));
            AD::TimerPacket read;
            QVERIFY2(AD::readTimer(data, read), qPrintable(id));
            QCOMPARE(read.period, number(r.value(QStringLiteral("period"))));
            QCOMPARE(read.version, number(r.value(QStringLiteral("version"))));
            QCOMPARE(read.atMs, number(r.value(QStringLiteral("at"))));
            QCOMPARE(read.byReceiver, r.value(QStringLiteral("byReceiver")).toBool());
            QCOMPARE(read.byDefault, r.value(QStringLiteral("default")).toBool());
        } else if (kind == QStringLiteral("personTag")) {
            const int k = f.value(QStringLiteral("kind")).toString() == QStringLiteral("text") ? AD::kindText
                                                                                          : AD::kindFile;
            const QByteArray built = AD::endPacket(k, unhex(f.value(QStringLiteral("anchor"))),
                                                   number(f.value(QStringLiteral("sent"))),
                                                   number(f.value(QStringLiteral("period"))));
            QVERIFY2(hex(built) == want, qPrintable(id));
            AD::EndPacket read;
            QVERIFY2(AD::readEnd(data, read), qPrintable(id));
            QCOMPARE(read.kind, r.value(QStringLiteral("kind")).toInt());
            QCOMPARE(hex(read.anchor), r.value(QStringLiteral("anchor")).toString());
            QVERIFY(read.author.isEmpty());
            QCOMPARE(read.sentSeconds, number(r.value(QStringLiteral("sent"))));
            QCOMPARE(read.period, number(r.value(QStringLiteral("period"))));
        } else if (kind == QStringLiteral("groupTag")) {
            const bool text = f.value(QStringLiteral("kind")).toString() == QStringLiteral("text");
            const QByteArray anchor =
                text ? AD::textAnchor(static_cast<quint32>(number(f.value(QStringLiteral("messageId")))))
                     : unhex(f.value(QStringLiteral("anchor")));
            const QByteArray built =
                AD::groupEndPacket(text ? AD::kindText : AD::kindFile, anchor, unhex(f.value(QStringLiteral("author"))),
                                   number(f.value(QStringLiteral("sent"))), number(f.value(QStringLiteral("period"))));
            QVERIFY2(hex(built) == want, qPrintable(id));
            AD::EndPacket read;
            QVERIFY2(AD::readGroupEnd(data, read), qPrintable(id));
            QCOMPARE(read.kind, r.value(QStringLiteral("kind")).toInt());
            QCOMPARE(hex(read.anchor), r.value(QStringLiteral("anchor")).toString());
            QCOMPARE(hex(read.author), r.value(QStringLiteral("author")).toString());
            QCOMPARE(read.sentSeconds, number(r.value(QStringLiteral("sent"))));
            QCOMPARE(read.period, number(r.value(QStringLiteral("period"))));
        } else {
            QFAIL(qPrintable(QStringLiteral("an unknown kind of packet: ") + id));
        }
    }
}

void TestAirAutoDelete::aReaderDropsWhatTheContractDrops()
{
    int kept = 0;
    const QJsonArray all = family("drops");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString id = c.value(QStringLiteral("id")).toString() + QStringLiteral(": ")
                           + c.value(QStringLiteral("why")).toString();
        const QByteArray data = unhex(c.value(QStringLiteral("hex")));
        const QString kind = c.value(QStringLiteral("kind")).toString();
        bool read = false;
        if (kind == QStringLiteral("personSetting")) {
            AD::TimerPacket timer;
            read = AD::readTimer(data, timer);
        } else if (kind == QStringLiteral("personTag")) {
            AD::EndPacket end;
            read = AD::readEnd(data, end);
        } else if (kind == QStringLiteral("groupTag")) {
            AD::EndPacket end;
            read = AD::readGroupEnd(data, end);
        } else {
            QFAIL(qPrintable(QStringLiteral("an unknown kind of packet: ") + id));
        }
        QVERIFY2(read == !c.value(QStringLiteral("read")).isNull(), qPrintable(id));
        kept += read ? 1 : 0;
    }
    // One packet whose unknown flag bits are ignored.
    QCOMPARE(kept, 1);
}

void TestAirAutoDelete::whoHasATimer()
{
    const QJsonArray all = family("may");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QJsonObject f = c.value(QStringLiteral("facts")).toObject();
        const QString chat = f.value(QStringLiteral("chat")).toString();
        const bool offers = AD::offersTimer(chat == QStringLiteral("person"), chat == QStringLiteral("saved"),
                                            flag(f, "community", false), flag(f, "contact", true),
                                            flag(f, "blocked", false), flag(f, "member", true),
                                            f.value(QStringLiteral("role")).toString() == QStringLiteral("observer"));
        QVERIFY2(offers == (c.value(QStringLiteral("expect")).toString() == QStringLiteral("control")),
                 qPrintable(c.value(QStringLiteral("name")).toString()));
    }
}

void TestAirAutoDelete::aPacket165ThatComes()
{
    const QJsonArray all = family("person");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const AD::Outcome got = AD::take(timerOf(c.value(QStringLiteral("held")).toObject()),
                                         unhex(c.value(QStringLiteral("hex"))),
                                         c.value(QStringLiteral("meKeyLower")).toBool());
        const QJsonObject x = c.value(QStringLiteral("expect")).toObject();
        QVERIFY2(got.held == timerOf(x.value(QStringLiteral("held")).toObject()),
                 qPrintable(name + QStringLiteral(": ") + describe(got.held)));
        QVERIFY2(got.line == lineOf(x.value(QStringLiteral("line"))), qPrintable(name));
        QVERIFY2(got.sends == x.value(QStringLiteral("answers")).toBool(), qPrintable(name));
        QVERIFY2(got.confirmed == confirmedOf(x.value(QStringLiteral("confirmed"))), qPrintable(name));
    }
}

void TestAirAutoDelete::aChangeMadeHere()
{
    const QJsonArray all = family("set");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonObject x = c.value(QStringLiteral("expect")).toObject();
        const qint64 period = number(c.value(QStringLiteral("period")));
        const bool byDefault = c.value(QStringLiteral("default")).toBool();
        if (c.value(QStringLiteral("chat")).toString() == QStringLiteral("person")) {
            const AD::Outcome got = AD::set(timerOf(c.value(QStringLiteral("held")).toObject()), period,
                                            number(c.value(QStringLiteral("now"))), byDefault);
            QVERIFY2(got.held == timerOf(x.value(QStringLiteral("held")).toObject()), qPrintable(name));
            QVERIFY2(got.line == lineOf(x.value(QStringLiteral("line"))), qPrintable(name));
            QVERIFY2(got.sends == x.value(QStringLiteral("sends")).toBool(), qPrintable(name));
        } else {
            const qint64 held = number(c.value(QStringLiteral("held")));
            const AD::Line got = AD::ownLine(held, period, byDefault);
            QVERIFY2(got == lineOf(x.value(QStringLiteral("line"))), qPrintable(name));
            QVERIFY2(number(x.value(QStringLiteral("held"))) == (got == AD::Line::None ? held : period),
                     qPrintable(name));
            // Our own timer in a group sends nothing.
            QVERIFY2(!x.value(QStringLiteral("sends")).toBool(), qPrintable(name));
        }
    }
}

void TestAirAutoDelete::twoDevicesSettleOnOneTimer()
{
    const QJsonArray all = family("scenarios");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        Pair pair;
        for (const QJsonValue& step : c.value(QStringLiteral("steps")).toArray()) {
            pair.step(step.toObject());
        }
        const QJsonObject x = c.value(QStringLiteral("expect")).toObject();
        for (const QString& device : {QStringLiteral("A"), QStringLiteral("B")}) {
            const QString at = name + QLatin1Char(' ') + device;
            const QJsonObject want = x.value(device).toObject();
            const AD::Timer held = pair.held.value(device);
            QVERIFY2(held.period == number(want.value(QStringLiteral("period"))), qPrintable(at));
            QVERIFY2(held.version == number(want.value(QStringLiteral("version"))), qPrintable(at));
            const QJsonValue changer = want.value(QStringLiteral("changer"));
            const QString heldChanger = held.changer == AD::Changer::Nobody
                                            ? QString()
                                            : (held.changer == AD::Changer::Me ? device : Pair::other(device));
            QVERIFY2(heldChanger == (changer.isString() ? changer.toString() : QString()), qPrintable(at));
            QStringList lines;
            for (const QJsonValue& line : want.value(QStringLiteral("lines")).toArray()) {
                lines.append(line.toString());
            }
            QVERIFY2(pair.lines.value(device) == lines, qPrintable(at));
            QVERIFY2(pair.confirmed.value(device) == confirmedOf(want.value(QStringLiteral("confirmed"))),
                     qPrintable(at));
            QVERIFY2(pair.wire.value(device).size() == want.value(QStringLiteral("waiting")).toInt(),
                     qPrintable(at));
        }
    }
}

void TestAirAutoDelete::whenAMessageGoes()
{
    const QJsonArray all = family("expiry");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonObject f = c.value(QStringLiteral("facts")).toObject();
        const QString chat = f.value(QStringLiteral("chat")).toString();
        const bool ours = f.value(QStringLiteral("ours")).toBool();
        const qint64 time = number(f.value(QStringLiteral("time")));
        const qint64 arrived = f.contains(QStringLiteral("arrived")) ? number(f.value(QStringLiteral("arrived")))
                                                                    : time;
        AD::EndPacket end;
        const bool tagged = f.contains(QStringLiteral("tag"));
        if (tagged) {
            const QJsonObject tag = f.value(QStringLiteral("tag")).toObject();
            end.kind = AD::kindText;
            end.sentSeconds = number(tag.value(QStringLiteral("sent")));
            end.period = number(tag.value(QStringLiteral("period")));
        }
        QVector<AD::Change> changes;
        for (const QJsonValue& change : f.value(QStringLiteral("changes")).toArray()) {
            const QJsonObject o = change.toObject();
            AD::Change made;
            made.version = number(o.value(QStringLiteral("version")));
            made.period = number(o.value(QStringLiteral("period")));
            made.atMs = number(o.value(QStringLiteral("at")));
            changes.append(made);
        }
        qint64 expires = 0;
        if (chat == QStringLiteral("group")) {
            expires = AD::groupEnd(ours, arrived, tagged ? &end : nullptr);
        } else if (chat != QStringLiteral("saved")) {
            expires = AD::personEnd(ours, time, arrived, tagged ? &end : nullptr, changes);
        }
        const QJsonObject x = c.value(QStringLiteral("expect")).toObject();
        const QJsonValue want = x.value(QStringLiteral("expires"));
        QVERIFY2(expires == (want.isNull() ? 0 : number(want)), qPrintable(name));
        QVERIFY2(AD::keeps(expires, number(f.value(QStringLiteral("now")))) == x.value(QStringLiteral("keep")).toBool(),
                 qPrintable(name));
    }
}

void TestAirAutoDelete::aDeviceKeepsTheNewestChanges()
{
    QVector<AD::Change> kept;
    for (qint64 version = 20; version >= 1; --version) {
        AD::Change change;
        change.version = version;
        change.period = version * AD::hour;
        change.atMs = 1000 * version;
        kept = AD::keep(kept, change);
    }
    QCOMPARE(kept.size(), constants.value(QStringLiteral("keptChanges")).toInt());
    // The oldest kept is version 5, the newest version 20.
    QCOMPARE(kept.first().version, qint64{5});
    QCOMPARE(kept.last().version, qint64{20});
}

void TestAirAutoDelete::theAuthorsEndIsFinal()
{
    const QJsonArray all = family("ends");
    QVERIFY(!all.isEmpty());
    const auto endOf = [](const QJsonValue& value) {
        const QJsonObject o = value.toObject();
        AD::HeldEnd made;
        made.firstHand = o.value(QStringLiteral("firstHand")).toBool();
        made.expiresMs = number(o.value(QStringLiteral("expires")));
        return made;
    };
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonValue heldValue = c.value(QStringLiteral("held"));
        const AD::HeldEnd held = endOf(heldValue);
        const AD::HeldEnd got =
            AD::takeEnd(heldValue.isObject() ? &held : nullptr, endOf(c.value(QStringLiteral("incoming"))));
        const AD::HeldEnd want = endOf(c.value(QStringLiteral("expect")));
        QVERIFY2(got.firstHand == want.firstHand, qPrintable(name));
        QVERIFY2(got.expiresMs == want.expiresMs, qPrintable(name));
    }
}

void TestAirAutoDelete::theEndsSentAgainToAMemberWhoJoins()
{
    const QJsonArray all = family("resend");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        QVector<AD::Own> own;
        for (const QJsonValue& message : c.value(QStringLiteral("own")).toArray()) {
            const QJsonObject o = message.toObject();
            AD::Own made;
            made.id = o.value(QStringLiteral("id")).toString();
            made.sentSeconds = number(o.value(QStringLiteral("sent")));
            made.expiresMs = number(o.value(QStringLiteral("expires")));
            own.append(made);
        }
        QStringList got;
        for (const AD::Own& message : AD::resend(own, number(c.value(QStringLiteral("now"))))) {
            got.append(message.id);
        }
        QStringList want;
        for (const QJsonValue& id : c.value(QStringLiteral("expect")).toArray()) {
            want.append(id.toString());
        }
        QVERIFY2(got == want, qPrintable(c.value(QStringLiteral("name")).toString()));
    }
}

/**
 * Section 6, rules 2 and 3a: the end of a private message of a group, kind 3, read and dropped as a
 * packet; which private text of its author it names; and that it never goes again to a member who
 * joins.
 */
void TestAirAutoDelete::theEndsOfPrivateMessagesAsTheVectorsSay()
{
    const QJsonArray all = family("privateEnds");
    QCOMPARE(all.size(), 16);
    int packets = 0;
    int binds = 0;
    int resends = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString type = c.value(QStringLiteral("type")).toString();
        const QString name = c.value(QStringLiteral("name")).toString();
        if (type == QLatin1String("packet")) {
            const QByteArray data = unhex(c.value(QStringLiteral("hex")));
            AD::EndPacket read;
            const bool group = c.value(QStringLiteral("kind")).toString() == QLatin1String("groupTag");
            const bool taken = group ? AD::readGroupEnd(data, read) : AD::readEnd(data, read);
            const QJsonValue want = c.value(QStringLiteral("read"));
            QVERIFY2(taken == !want.isNull(), qPrintable(name));
            if (taken) {
                const QJsonObject r = want.toObject();
                QCOMPARE(read.kind, AD::kindPrivate);
                QCOMPARE(read.kind, r.value(QStringLiteral("kind")).toInt());
                QCOMPARE(hex(read.anchor), r.value(QStringLiteral("anchor")).toString());
                QCOMPARE(hex(read.author), r.value(QStringLiteral("author")).toString());
                QCOMPARE(read.sentSeconds, number(r.value(QStringLiteral("sent"))));
                QCOMPARE(read.period, number(r.value(QStringLiteral("period"))));
                QCOMPARE(hex(AD::groupEndPacket(read.kind, read.anchor, read.author, read.sentSeconds, read.period)),
                         c.value(QStringLiteral("hex")).toString());
            }
            ++packets;
        } else if (type == QLatin1String("bind")) {
            QVector<AD::PrivateText> texts;
            for (const QJsonValue& one : c.value(QStringLiteral("texts")).toArray()) {
                AD::PrivateText text;
                text.arrivedMs = number(one.toObject().value(QStringLiteral("arrived")));
                text.anchor = unhex(one.toObject().value(QStringLiteral("anchor")));
                texts.append(text);
            }
            const QJsonObject end = c.value(QStringLiteral("end")).toObject();
            const AD::PrivateBind got =
                AD::bindPrivate(texts, unhex(end.value(QStringLiteral("anchor"))),
                                number(end.value(QStringLiteral("arrived"))),
                                end.value(QStringLiteral("privately")).toBool(),
                                end.value(QStringLiteral("firstHand")).toBool());
            const QJsonObject want = c.value(QStringLiteral("expect")).toObject();
            const QJsonValue index = want.value(QStringLiteral("binds"));
            QVERIFY2(got.binds == (index.isNull() ? -1 : index.toInt()), qPrintable(name));
            QVERIFY2(got.takesAnchor == want.value(QStringLiteral("takesAnchor")).toBool(), qPrintable(name));
            ++binds;
        } else if (type == QLatin1String("resend")) {
            QVector<AD::Own> own;
            for (const QJsonValue& message : c.value(QStringLiteral("own")).toArray()) {
                const QJsonObject o = message.toObject();
                AD::Own made;
                made.id = o.value(QStringLiteral("id")).toString();
                made.sentSeconds = number(o.value(QStringLiteral("sent")));
                made.expiresMs = number(o.value(QStringLiteral("expires")));
                made.isPrivate = o.value(QStringLiteral("private")).toBool();
                own.append(made);
            }
            QStringList got;
            for (const AD::Own& message : AD::resend(own, number(c.value(QStringLiteral("now"))))) {
                got.append(message.id);
            }
            QStringList want;
            for (const QJsonValue& id : c.value(QStringLiteral("expect")).toArray()) {
                want.append(id.toString());
            }
            QVERIFY2(got == want, qPrintable(name));
            ++resends;
        } else {
            QFAIL(qPrintable(QStringLiteral("an unknown case: ") + name));
        }
    }
    QCOMPARE(packets, 5);
    QCOMPARE(binds, 10);
    QCOMPARE(resends, 1);
    // The id an author gives its private text: 4 bytes, never all zero, then 28 zero bytes.
    for (int i = 0; i < 64; ++i) {
        const QByteArray anchor = AD::privateAnchor();
        QCOMPARE(anchor.size(), AD::anchorLength);
        QVERIFY(anchor.left(4) != QByteArray(4, '\0'));
        QCOMPARE(anchor.mid(4), QByteArray(AD::anchorLength - 4, '\0'));
    }
}

/**
 * Section 8, rule 1 (version 2.1): a relayed end of a group only privately from the member whose
 * serve stored that very row here, within 60 s of its storing; the author's own whatever brought
 * it.
 */
void TestAirAutoDelete::aRelayedEndAsTheVectorsSay()
{
    const QJsonArray all = family("relayed");
    QCOMPARE(all.size(), 10);
    int taken = 0;
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonObject end = c.value(QStringLiteral("end")).toObject();
        const QJsonObject row = c.value(QStringLiteral("row")).toObject();
        const bool got = AD::takesGroupEnd(end.value(QStringLiteral("from")).toString(),
                                           end.value(QStringLiteral("author")).toString(),
                                           end.value(QStringLiteral("privately")).toBool(),
                                           number(end.value(QStringLiteral("arrived"))),
                                           row.value(QStringLiteral("servedBy")).toString(),
                                           number(row.value(QStringLiteral("stored"))));
        QVERIFY2(got == c.value(QStringLiteral("expect")).toBool(), qPrintable(name));
        taken += got ? 1 : 0;
    }
    QCOMPARE(taken, 4);
}

void TestAirAutoDelete::theTimeLeftUnderTheMenu()
{
    const QJsonArray all = family("remaining");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const AD::Name got =
            AD::remaining(number(c.value(QStringLiteral("expires"))), number(c.value(QStringLiteral("now"))));
        QVERIFY2(got == nameOf(c.value(QStringLiteral("expect")).toObject()),
                 qPrintable(QStringLiteral("left %1").arg(number(c.value(QStringLiteral("leftSeconds"))))));
    }
}

void TestAirAutoDelete::servesAndBackups()
{
    const QJsonArray all = family("serve");
    QVERIFY(!all.isEmpty());
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString name = c.value(QStringLiteral("name")).toString();
        const QJsonValue end = c.value(QStringLiteral("expires"));
        const qint64 expires = end.isNull() ? 0 : number(end);
        const qint64 now = number(c.value(QStringLiteral("now")));
        QVERIFY2(AD::serves(expires, now) == c.value(QStringLiteral("serves")).toBool(), qPrintable(name));
        QVERIFY2(AD::keeps(expires, now) == c.value(QStringLiteral("backup")).toBool(), qPrintable(name));
    }
}

void TestAirAutoDelete::theDefaultOfAChatThatBegins()
{
    const QJsonArray all = family("newChat");
    QVERIFY(!all.isEmpty());
    const QHash<QString, AD::Begins> kinds{{QStringLiteral("contact"), AD::Begins::Contact},
                                           {QStringLiteral("groupCreated"), AD::Begins::GroupCreated},
                                           {QStringLiteral("groupJoined"), AD::Begins::GroupJoined},
                                           {QStringLiteral("saved"), AD::Begins::Saved},
                                           {QStringLiteral("existing"), AD::Begins::Existing}};
    for (const QJsonValue& value : all) {
        const QJsonObject c = value.toObject();
        const QString kind = c.value(QStringLiteral("kind")).toString();
        QVERIFY2(kinds.contains(kind), qPrintable(kind));
        const qint64 period = number(c.value(QStringLiteral("default")));
        const QString name = kind + QLatin1Char(' ') + QString::number(period);
        const QJsonObject x = c.value(QStringLiteral("expect")).toObject();
        AD::Timer person;
        const bool begins = AD::defaultTimer(kinds.value(kind), period, number(c.value(QStringLiteral("now"))),
                                             person);
        if (x.value(QStringLiteral("person")).isNull()) {
            QVERIFY2(!begins, qPrintable(name));
        } else {
            QVERIFY2(begins, qPrintable(name));
            QVERIFY2(person == timerOf(x.value(QStringLiteral("person")).toObject()), qPrintable(name));
        }
        const qint64 own = AD::defaultOwn(kinds.value(kind), period);
        const QJsonValue wantOwn = x.value(QStringLiteral("own"));
        QVERIFY2(own == (wantOwn.isNull() ? 0 : number(wantOwn)), qPrintable(name));
        const AD::Line line = begins ? AD::Line::OurDefault : (own != 0 ? AD::ownLine(0, own, true) : AD::Line::None);
        QVERIFY2(line == lineOf(x.value(QStringLiteral("line"))), qPrintable(name));
        QVERIFY2(begins == x.value(QStringLiteral("sends")).toBool(), qPrintable(name));
    }
}

QTEST_GUILESS_MAIN(TestAirAutoDelete)
#include "airautodelete_test.moc"
