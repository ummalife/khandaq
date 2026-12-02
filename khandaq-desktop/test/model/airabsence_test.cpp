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

// KHANDAQ (01.12.2026, inbox #104): where "Unread messages" goes as the window of a chat is back on
// the screen (Air::absenceLineOf), against the cases the clients share, read where the repository
// keeps them (tools/absence/absence_vectors.json), then what those do not say. What the view makes
// of it is in chatdisplayorder_test.

#include "src/model/air/airabsence.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_ABSENCE_VECTORS
#error "KHANDAQ_ABSENCE_VECTORS names tools/absence/absence_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air;

namespace {

constexpr qint64 second = 1000;
/** When the window went off the screen. */
constexpr qint64 leaving = 1700000000000;
/** When the window was back. */
constexpr qint64 back = leaving + 3600 * second;

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_ABSENCE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

qint64 numberIn(const QJsonObject& object, const QString& name)
{
    return static_cast<qint64>(object.value(name).toDouble());
}

bool flagIn(const QJsonObject& object, const QString& name)
{
    return object.value(name).toBool();
}

QVector<AbsenceEntry> entriesOf(const QJsonArray& rows)
{
    QVector<AbsenceEntry> shown;
    for (const QJsonValue& row : rows) {
        const QJsonObject came = row.toObject();
        AbsenceEntry entry;
        entry.arrival = numberIn(came, QStringLiteral("arrival"));
        entry.dateMs = numberIn(came, QStringLiteral("dateMs"));
        entry.counts = flagIn(came, QStringLiteral("counts"));
        entry.entry = numberIn(came, QStringLiteral("entry"));
        shown.append(entry);
    }
    return shown;
}

Absence absenceOf(const QJsonObject& how)
{
    Absence absence;
    absence.nextArrival = numberIn(how, QStringLiteral("nextArrival"));
    absence.leftMs = numberIn(how, QStringLiteral("leftMs"));
    absence.atEnd = flagIn(how, QStringLiteral("atEnd"));
    absence.backMs = numberIn(how, QStringLiteral("backMs"));
    absence.catchesUp = flagIn(how, QStringLiteral("catchesUp"));
    absence.touched = flagIn(how, QStringLiteral("touched"));
    return absence;
}

} // namespace

class TestAirAbsence : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theTimesAreThoseOfTheRule();
    void casesOfTheClients_data();
    void casesOfTheClients();
    void vectorK_backTwiceWithNothingBetween();
    void aLogNeverLeftIsInNoAbsence();
};

void TestAirAbsence::initTestCase()
{
    const QJsonObject doc = vectors();
    QVERIFY2(!doc.value(QStringLiteral("cases")).toArray().isEmpty(),
             "tools/absence/absence_vectors.json was not read: " KHANDAQ_ABSENCE_VECTORS);
}

void TestAirAbsence::theTimesAreThoseOfTheRule()
{
    const QJsonObject doc = vectors();
    QCOMPARE(absenceSlackMs, numberIn(doc, QStringLiteral("slackMs")));
    QCOMPARE(absenceCatchUpMs, numberIn(doc, QStringLiteral("catchUpMs")));
}

void TestAirAbsence::casesOfTheClients_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors().value(QStringLiteral("cases")).toArray()) {
        const QJsonObject item = value.toObject();
        const QString tag = item.value(QStringLiteral("letter")).toString() + QStringLiteral(": ")
                            + item.value(QStringLiteral("says")).toString();
        QTest::newRow(qPrintable(tag)) << item;
    }
}

void TestAirAbsence::casesOfTheClients()
{
    QFETCH(QJsonObject, item);
    const Absence absence = absenceOf(item.value(QStringLiteral("absence")).toObject());
    const qint64 nowMs = numberIn(item, QStringLiteral("nowMs"));
    const QJsonObject expect = item.value(QStringLiteral("expect")).toObject();

    const AbsenceLine line =
        absenceLineOf(entriesOf(item.value(QStringLiteral("shown")).toArray()), absence, nowMs);
    QCOMPARE(static_cast<qint64>(line.count), numberIn(expect, QStringLiteral("count")));
    QCOMPARE(line.entry, numberIn(expect, QStringLiteral("entry")));
    QCOMPARE(line.moves, flagIn(expect, QStringLiteral("moves")));
    QCOMPARE(absenceGoesOn(absence, nowMs), flagIn(expect, QStringLiteral("goesOn")));
}

void TestAirAbsence::vectorK_backTwiceWithNothingBetween()
{
    QVector<AbsenceEntry> shown;
    for (int i = 10; i < 13; ++i) {
        AbsenceEntry entry;
        entry.arrival = i;
        entry.dateMs = leaving + i * second;
        entry.counts = true;
        entry.entry = i;
        shown.append(entry);
    }
    Absence absence;
    absence.nextArrival = 10;
    absence.leftMs = leaving;
    absence.atEnd = true;
    absence.backMs = back;
    QCOMPARE(absenceLineOf(shown, absence, back).count, 3);

    absence.nextArrival = 13;
    absence.leftMs = back + second;
    absence.backMs = back + 2 * second;
    const AbsenceLine again = absenceLineOf(shown, absence, absence.backMs);
    QCOMPARE(again.count, 0);
    QVERIFY(!again.moves);
}

/** What comes to it is seen as it comes. */
void TestAirAbsence::aLogNeverLeftIsInNoAbsence()
{
    QVERIFY(!absenceGoesOn(Absence(), back));
    AbsenceEntry entry;
    entry.arrival = 10;
    entry.dateMs = back;
    entry.counts = true;
    entry.entry = 10;
    QCOMPARE(absenceLineOf(QVector<AbsenceEntry>{entry}, Absence(), back).count, 0);
}

QTEST_GUILESS_MAIN(TestAirAbsence)
#include "airabsence_test.moc"
