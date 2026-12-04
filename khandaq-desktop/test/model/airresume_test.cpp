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

// KHANDAQ (inbox #123): where a chat opens again, against the cases every client reads, where the
// repository keeps them (tools/resume-position/resume_vectors.json, docs/DESIGN-resume-position.md).

#include "src/model/air/airlocalstore.h"
#include "src/model/air/airresume.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

#ifndef KHANDAQ_RESUME_VECTORS
#error "KHANDAQ_RESUME_VECTORS names tools/resume-position/resume_vectors.json (cmake/Testing.cmake)"
#endif

using namespace Air::Resume;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_RESUME_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

Row::Kind kindOf(const QString& kind)
{
    if (kind == QLatin1String("day")) {
        return Row::Kind::Day;
    }
    if (kind == QLatin1String("service")) {
        return Row::Kind::Service;
    }
    if (kind == QLatin1String("unread")) {
        return Row::Kind::Unread;
    }
    return Row::Kind::Message;
}

QString placeText(const Place& place)
{
    return place.atEnd ? QStringLiteral("end")
                       : QStringLiteral("%1 %2").arg(place.anchor).arg(place.offset);
}

QString expectedPlace(const QJsonObject& expect)
{
    if (expect.value(QLatin1String("at")).toString() == QLatin1String("end")) {
        return QStringLiteral("end");
    }
    return QStringLiteral("%1 %2")
        .arg(expect.value(QLatin1String("anchor")).toString())
        .arg(expect.value(QLatin1String("offset")).toDouble());
}

QString openText(const OpenAt& open)
{
    QString at;
    switch (open.at) {
    case OpenAt::At::Unread:
        at = QStringLiteral("unread");
        break;
    case OpenAt::At::Mention:
        at = QStringLiteral("mention ") + open.message;
        break;
    case OpenAt::At::Reaction:
        at = QStringLiteral("reaction ") + open.message;
        break;
    case OpenAt::At::Place:
        at = QStringLiteral("place %1 %2").arg(open.message).arg(open.offset);
        break;
    case OpenAt::At::End:
        at = QStringLiteral("end");
        break;
    }
    return at + (open.forget ? QStringLiteral(" forget") : QString());
}

QString expectedOpen(const QJsonObject& expect)
{
    const QString at = expect.value(QLatin1String("at")).toString();
    QString text = at;
    if (at == QLatin1String("mention") || at == QLatin1String("reaction")) {
        text += QLatin1Char(' ') + expect.value(QLatin1String("msg")).toString();
    } else if (at == QLatin1String("place")) {
        text = QStringLiteral("place %1 %2")
                   .arg(expect.value(QLatin1String("msg")).toString())
                   .arg(expect.value(QLatin1String("offset")).toDouble());
    }
    return text + (expect.value(QLatin1String("forget")).toBool() ? QStringLiteral(" forget") : QString());
}
} // namespace

class TestAirResume : public QObject
{
    Q_OBJECT
private slots:
    void theCapIsTheOneOfTheRule();
    void everyPlaceCase();
    void everyOpenCase();
    void everyCountCase();
    void aKeptPlaceIsSavedAndGoesWithItsChat();
};

void TestAirResume::theCapIsTheOneOfTheRule()
{
    QCOMPARE(vectors().value(QLatin1String("countCap")).toInt(), countCap);
}

void TestAirResume::everyPlaceCase()
{
    const QJsonArray cases = vectors().value(QLatin1String("place")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QVector<Row> rows;
        for (const QJsonValue& rowValue : one.value(QLatin1String("rows")).toArray()) {
            const QJsonObject object = rowValue.toObject();
            Row row;
            row.kind = kindOf(object.value(QLatin1String("kind")).toString());
            row.id = object.value(QLatin1String("id")).toString();
            row.top = object.value(QLatin1String("top")).toDouble();
            row.bottom = object.value(QLatin1String("bottom")).toDouble();
            rows.append(row);
        }
        const QJsonObject view = one.value(QLatin1String("view")).toObject();
        const Place said = place(rows, view.value(QLatin1String("top")).toDouble(),
                                 view.value(QLatin1String("bottom")).toDouble());
        QVERIFY2(placeText(said) == expectedPlace(one.value(QLatin1String("expect")).toObject()),
                 qPrintable(one.value(QLatin1String("letter")).toString() + QStringLiteral(": ") + placeText(said)));
    }
}

void TestAirResume::everyOpenCase()
{
    const QJsonArray cases = vectors().value(QLatin1String("open")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject rowObject = one.value(QLatin1String("row")).toObject();
        RowFacts row;
        row.unread = rowObject.value(QLatin1String("unread")).toInt();
        row.mentionTarget = rowObject.value(QLatin1String("mentionTarget")).toString();
        row.reactionTarget = rowObject.value(QLatin1String("reactionTarget")).toString();
        Place kept;
        const QJsonValue keptValue = one.value(QLatin1String("kept"));
        const bool hasKept = keptValue.isObject();
        if (hasKept) {
            const QJsonObject object = keptValue.toObject();
            kept.atEnd = object.value(QLatin1String("at")).toString() == QLatin1String("end");
            kept.anchor = object.value(QLatin1String("anchor")).toString();
            kept.offset = object.value(QLatin1String("offset")).toDouble();
            kept.time = static_cast<qint64>(object.value(QLatin1String("time")).toDouble());
        }
        QVector<Held> messages;
        for (const QJsonValue& heldValue : one.value(QLatin1String("messages")).toArray()) {
            const QJsonObject object = heldValue.toObject();
            Held held;
            held.id = object.value(QLatin1String("id")).toString();
            held.time = static_cast<qint64>(object.value(QLatin1String("time")).toDouble());
            messages.append(held);
        }
        const OpenAt said = openAt(row, hasKept ? &kept : nullptr, messages,
                                   one.value(QLatin1String("cleared")).toBool());
        QVERIFY2(openText(said) == expectedOpen(one.value(QLatin1String("expect")).toObject()),
                 qPrintable(one.value(QLatin1String("letter")).toString() + QStringLiteral(": ") + openText(said)));
    }
}

void TestAirResume::everyCountCase()
{
    const QJsonArray cases = vectors().value(QLatin1String("count")).toArray();
    QVERIFY(!cases.isEmpty());
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        QVector<Shown> messages;
        for (const QJsonValue& messageValue : one.value(QLatin1String("messages")).toArray()) {
            const QJsonObject object = messageValue.toObject();
            Shown shown;
            shown.id = object.value(QLatin1String("id")).toString();
            shown.ours = object.value(QLatin1String("ours")).toBool();
            shown.seen = object.value(QLatin1String("seen")).toBool();
            shown.top = object.value(QLatin1String("top")).toDouble();
            shown.bottom = object.value(QLatin1String("bottom")).toDouble();
            messages.append(shown);
        }
        const QJsonObject view = one.value(QLatin1String("view")).toObject();
        const Button said = button(messages, view.value(QLatin1String("top")).toDouble(),
                                   view.value(QLatin1String("bottom")).toDouble(),
                                   one.value(QLatin1String("hidden")).toBool());
        const QJsonObject expect = one.value(QLatin1String("expect")).toObject();
        const QString letter = one.value(QLatin1String("letter")).toString();
        QVERIFY2(said.shown == expect.value(QLatin1String("shown")).toBool(), qPrintable(letter));
        QVERIFY2(said.count == expect.value(QLatin1String("count")).toInt(), qPrintable(letter));
        QVERIFY2(said.text == expect.value(QLatin1String("text")).toString(), qPrintable(letter));
    }
}

/** The store keeps the place of a chat across a restart; the end, a contact forgotten or a group's history removed takes it. */
void TestAirResume::aKeptPlaceIsSavedAndGoesWithItsChat()
{
    const QString key = QString(QStringLiteral("AB")).repeated(32);
    const QString group = QString(QStringLiteral("5E")).repeated(32);
    const QString person = QStringLiteral("f:") + key;
    const QString room = QStringLiteral("c:") + group;
    Air::LocalStore store;
    QVERIFY(store.resumePlace(person).atEnd);
    Place place;
    place.atEnd = false;
    place.anchor = QStringLiteral("41");
    place.offset = -12;
    place.time = 40000;
    QVERIFY(store.setResumePlace(person, place));
    QVERIFY(!store.setResumePlace(person, place));
    QVERIFY(store.setResumePlace(room, place));

    Air::LocalStore again;
    again.load(store.save(), QDateTime::currentDateTime());
    const Place kept = again.resumePlace(person);
    QVERIFY(!kept.atEnd);
    QCOMPARE(kept.anchor, QStringLiteral("41"));
    QCOMPARE(kept.offset, -12.0);
    QCOMPARE(kept.time, static_cast<qint64>(40000));

    // The end forgets it: a chat opens at the end anyway.
    QVERIFY(again.setResumePlace(person, Place()));
    QVERIFY(again.resumePlace(person).atEnd);
    QVERIFY(again.setResumePlace(person, place));
    QVERIFY(again.forget(key));
    QVERIFY(again.resumePlace(person).atEnd);
    QVERIFY(again.forgetGroupHistory(group));
    QVERIFY(again.resumePlace(room).atEnd);
}

QTEST_GUILESS_MAIN(TestAirResume)
#include "airresume_test.moc"
