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

// KHANDAQ (task 29): voice notes and circles that play one after another (Air::PlayNext), against
// every vector of tools/play-next/play_next_vectors.json, read where the repository keeps it
// (docs/PLAY-NEXT.md). The speed of a chain goes through the player of voice notes itself, whose one
// speed is the app's.

#include "src/model/air/airplaynext.h"
#include "src/widget/air/airmediaparts.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#include <cmath>
#include <vector>

#ifndef KHANDAQ_PLAY_NEXT_VECTORS
#error "KHANDAQ_PLAY_NEXT_VECTORS names tools/play-next/play_next_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::PlayNext;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_PLAY_NEXT_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray cases(const QString& name)
{
    return vectors().value(name).toArray();
}

/** A number of the vectors, -1 for null. */
qint64 msOrNone(const QJsonValue& value)
{
    return value.isNull() || value.isUndefined() ? -1 : static_cast<qint64>(value.toDouble());
}

How howOf(const QString& name)
{
    static const QHash<QString, How> hows{
        {QStringLiteral("end"), How::End},           {QStringLiteral("pause"), How::Pause},
        {QStringLiteral("stop"), How::Stop},         {QStringLiteral("error"), How::Error},
        {QStringLiteral("call"), How::Call},         {QStringLiteral("audio"), How::Audio},
        {QStringLiteral("output"), How::Output},     {QStringLiteral("left"), How::Left},
        {QStringLiteral("background"), How::Background}, {QStringLiteral("record"), How::Record},
        {QStringLiteral("deleted"), How::Deleted},   {QStringLiteral("filtered"), How::Filtered},
    };
    if (!hows.contains(name)) {
        qFatal("A how the vectors name and the test does not know");
    }
    return hows.value(name);
}

Kind kindOf(const QString& name)
{
    static const QHash<QString, Kind> kinds{
        {QStringLiteral("voice"), Kind::Voice}, {QStringLiteral("circle"), Kind::Circle},
        {QStringLiteral("video"), Kind::Video}, {QStringLiteral("audio"), Kind::Audio},
        {QStringLiteral("photo"), Kind::Photo}, {QStringLiteral("file"), Kind::File},
        {QStringLiteral("text"), Kind::Text},   {QStringLiteral("service"), Kind::Service},
    };
    if (!kinds.contains(name)) {
        qFatal("A kind the vectors name and the test does not know");
    }
    return kinds.value(name);
}

Bytes bytesOf(const QString& name)
{
    static const QHash<QString, Bytes> bytes{
        {QStringLiteral("here"), Bytes::Here},
        {QStringLiteral("coming"), Bytes::Coming},
        {QStringLiteral("tap"), Bytes::Tap},
        {QStringLiteral("stopped"), Bytes::Stopped},
    };
    if (!bytes.contains(name)) {
        qFatal("Bytes the vectors name and the test does not know");
    }
    return bytes.value(name);
}

QString stepName(Step step)
{
    switch (step) {
    case Step::Play:
        return QStringLiteral("play");
    case Step::Wait:
        return QStringLiteral("wait");
    case Step::End:
    case Step::Pass:
        break;
    }
    return QStringLiteral("end");
}

Span spanOf(const QJsonValue& value)
{
    const QJsonObject object = value.toObject();
    return Span{object.value(QStringLiteral("top")).toDouble(),
                object.value(QStringLiteral("bottom")).toDouble()};
}

/** A speed of the vectors (1.25) in the percent of the app (125). */
int percentOf(double factor)
{
    return static_cast<int>(std::lround(factor * 100.0));
}
} // namespace

class TestAirPlayNext : public QObject
{
    Q_OBJECT

private slots:
    void theVectorsAreRead();
    void everyEndCase();
    void everyNextCase();
    void everyWaitCase();
    void everyFollowCase();
    void everySpeedCase();
};

/** Each section has its cases, and the constants are the client's: one gone is a file not read. */
void TestAirPlayNext::theVectorsAreRead()
{
    for (const char* name : {"ends", "next", "wait", "follow", "speed"}) {
        QVERIFY2(!cases(QLatin1String(name)).isEmpty(), name);
    }
    const QJsonObject constants = vectors().value(QStringLiteral("constants")).toObject();
    QCOMPARE(msOrNone(constants.value(QStringLiteral("wait-ms"))), waitMs);
    QCOMPARE(msOrNone(constants.value(QStringLiteral("hand-seek-tail-ms"))), handSeekTailMs);
    QCOMPARE(percentOf(constants.value(QStringLiteral("circle-speed")).toDouble()), circleSpeed);
}

/** How the one that played stopped, and whether the next one is looked for (goes_on). */
void TestAirPlayNext::everyEndCase()
{
    for (const QJsonValue& value : cases(QStringLiteral("ends"))) {
        const QJsonObject one = value.toObject();
        const QByteArray letter = one.value(QStringLiteral("letter")).toString().toUtf8();
        const bool said = goesOn(howOf(one.value(QStringLiteral("how")).toString()),
                                 msOrNone(one.value(QStringLiteral("seekLeftMs"))),
                                 one.value(QStringLiteral("stayedOpen")).toBool());
        const bool expected = one.value(QStringLiteral("expect"))
                                  .toObject()
                                  .value(QStringLiteral("goesOn"))
                                  .toBool();
        QVERIFY2(said == expected, letter.constData());
    }
}

/** The next one in the log, by its kind, its bytes, a hidden member's and a deleted one (next_step). */
void TestAirPlayNext::everyNextCase()
{
    for (const QJsonValue& value : cases(QStringLiteral("next"))) {
        const QJsonObject one = value.toObject();
        const QByteArray letter = one.value(QStringLiteral("letter")).toString().toUtf8();
        std::vector<Row> log;
        QStringList ids;
        for (const QJsonValue& entry : one.value(QStringLiteral("log")).toArray()) {
            const QJsonObject message = entry.toObject();
            Row row;
            row.kind = kindOf(message.value(QStringLiteral("kind")).toString());
            row.bytes = bytesOf(message.value(QStringLiteral("bytes")).toString());
            row.hidden = message.value(QStringLiteral("hidden")).toBool();
            row.deleted = message.value(QStringLiteral("deleted")).toBool();
            log.push_back(row);
            ids.append(message.value(QStringLiteral("id")).toString());
        }
        const Next next = nextAfter(log, ids.indexOf(one.value(QStringLiteral("ended")).toString()));
        const QJsonObject expected = one.value(QStringLiteral("expect")).toObject();
        QVERIFY2(stepName(next.step) == expected.value(QStringLiteral("step")).toString(),
                 letter.constData());
        const QJsonValue message = expected.value(QStringLiteral("msg"));
        const QString said = next.index >= 0 ? ids.at(next.index) : QString();
        QVERIFY2(message.isNull() ? said.isEmpty() : said == message.toString(), letter.constData());
    }
}

/** A wait for a next one whose bytes are coming (after_wait). */
void TestAirPlayNext::everyWaitCase()
{
    for (const QJsonValue& value : cases(QStringLiteral("wait"))) {
        const QJsonObject one = value.toObject();
        const QByteArray letter = one.value(QStringLiteral("letter")).toString().toUtf8();
        const QJsonValue event = one.value(QStringLiteral("event"));
        const qint64 eventAt =
            event.isObject() ? msOrNone(event.toObject().value(QStringLiteral("atMs"))) : -1;
        const Waited waited = afterWait(msOrNone(one.value(QStringLiteral("wholeAtMs"))),
                                        msOrNone(one.value(QStringLiteral("stoppedAtMs"))), eventAt);
        const QJsonObject expected = one.value(QStringLiteral("expect")).toObject();
        QVERIFY2((waited.plays ? QStringLiteral("play") : QStringLiteral("end"))
                     == expected.value(QStringLiteral("step")).toString(),
                 letter.constData());
        QVERIFY2(waited.atMs == msOrNone(expected.value(QStringLiteral("atMs"))), letter.constData());
    }
}

/** The log as the next one starts: whether it moves, where to, animated or placed, and whether it plays. */
void TestAirPlayNext::everyFollowCase()
{
    for (const QJsonValue& value : cases(QStringLiteral("follow"))) {
        const QJsonObject one = value.toObject();
        const QByteArray letter = one.value(QStringLiteral("letter")).toString().toUtf8();
        const Span view = spanOf(one.value(QStringLiteral("view")));
        const Follow said = follow(view, isSeen(spanOf(one.value(QStringLiteral("ended"))), view),
                                   spanOf(one.value(QStringLiteral("next"))),
                                   one.value(QStringLiteral("kind")).toString()
                                       == QLatin1String("circle"),
                                   one.value(QStringLiteral("byHand")).toBool(),
                                   one.value(QStringLiteral("reduceMotion")).toBool());
        const QJsonObject expected = one.value(QStringLiteral("expect")).toObject();
        QVERIFY2(said.move == expected.value(QStringLiteral("move")).toBool(), letter.constData());
        const QJsonValue top = expected.value(QStringLiteral("top"));
        QVERIFY2(top.isNull() ? !said.move : qFuzzyCompare(said.top, top.toDouble()),
                 letter.constData());
        QVERIFY2(said.animate == expected.value(QStringLiteral("animate")).toBool(),
                 letter.constData());
        QVERIFY2(said.plays == expected.value(QStringLiteral("plays")).toBool(), letter.constData());
    }
}

/**
 * The speed each one of a chain starts at: a voice note at the one speed of the player of voice notes,
 * which a change on the way sets for the ones after, a circle at circleSpeed.
 */
void TestAirPlayNext::everySpeedCase()
{
    AirVoicePlayer& player = AirVoicePlayer::instance();
    const int before = player.speed();
    for (const QJsonValue& value : cases(QStringLiteral("speed"))) {
        const QJsonObject one = value.toObject();
        const QByteArray letter = one.value(QStringLiteral("letter")).toString().toUtf8();
        player.setSpeed(percentOf(one.value(QStringLiteral("first")).toDouble()));
        QHash<int, int> changes;
        for (const QJsonValue& change : one.value(QStringLiteral("changes")).toArray()) {
            const QJsonArray pair = change.toArray();
            changes.insert(pair.at(0).toInt(), percentOf(pair.at(1).toDouble()));
        }
        QVector<int> said;
        const QJsonArray kinds = one.value(QStringLiteral("kinds")).toArray();
        for (int index = 0; index < kinds.size(); ++index) {
            said.append(speedOf(kindOf(kinds.at(index).toString()), player.speed()));
            // The person changes the speed while this one plays: the player keeps it.
            if (changes.contains(index)) {
                player.setSpeed(changes.value(index));
            }
        }
        QVector<int> expected;
        for (const QJsonValue& speed :
             one.value(QStringLiteral("expect")).toObject().value(QStringLiteral("speeds")).toArray()) {
            expected.append(percentOf(speed.toDouble()));
        }
        QVERIFY2(said == expected, letter.constData());
    }
    player.setSpeed(before);
}

QTEST_GUILESS_MAIN(TestAirPlayNext)
#include "airplaynext_test.moc"
