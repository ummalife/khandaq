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

// KHANDAQ (task 54, docs/CHATLIST-LINE.md rules 1 to 4): the words of the line under a chat's name
// (Air::ChatListLine) by the vectors of tools/chatlist-line, which the tests of iOS and Android
// read too: the sets of the line, every code point by them, and every case of the line.

#include "src/model/air/airchatlistline.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QJsonValue>
#include <QStringList>
#include <QtTest/QtTest>

#ifndef KHANDAQ_CHATLIST_LINE_VECTORS
#error "KHANDAQ_CHATLIST_LINE_VECTORS names the cases of tools/chatlist-line (cmake/Testing.cmake)"
#endif

using Air::ChatListLine::Range;

namespace {

QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_CHATLIST_LINE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QVector<uint> pointsOf(const QJsonArray& array)
{
    QVector<uint> points;
    for (const QJsonValue& value : array) {
        points.append(static_cast<uint>(value.toInt()));
    }
    return points;
}

/** The ranges of a set of the vectors; one that is no pair of points reads as an empty one. */
QVector<Range> rangesOf(const QJsonArray& array)
{
    QVector<Range> ranges;
    for (const QJsonValue& value : array) {
        const QVector<uint> ends = pointsOf(value.toArray());
        ranges.append(ends.size() == 2 ? Range(ends.at(0), ends.at(1)) : Range(1, 0));
    }
    return ranges;
}

QString hex(uint point)
{
    return QString::number(point, 16).toUpper();
}

/** Code points in hex, so that a failure says which one differs. */
QString textOf(const QVector<uint>& points)
{
    QStringList parts;
    for (const uint point : points) {
        parts.append(hex(point));
    }
    return parts.join(QLatin1Char(' '));
}

QString textOf(const QVector<Range>& ranges)
{
    QStringList parts;
    for (const Range& range : ranges) {
        parts.append(hex(range.first) + QLatin1Char('-') + hex(range.second));
    }
    return parts.join(QLatin1Char(' '));
}

bool inRanges(const QVector<Range>& ranges, uint point)
{
    for (const Range& range : ranges) {
        if (point >= range.first && point <= range.second) {
            return true;
        }
    }
    return false;
}

} // namespace

class TestAirChatListLine : public QObject
{
    Q_OBJECT
private slots:
    void theSetsAreThoseOfTheVectors();
    void everyCodePointIsAWordOrNotAsTheVectorsSay();
    void eachTextHasTheLineOfTheVectors_data();
    void eachTextHasTheLineOfTheVectors();
};

void TestAirChatListLine::theSetsAreThoseOfTheVectors()
{
    const QJsonObject all = vectors();
    QCOMPARE(all.value(QStringLiteral("contract")).toString(),
             QStringLiteral("docs/CHATLIST-LINE.md"));
    QCOMPARE(all.value(QStringLiteral("version")).toInt(), 1);
    QCOMPARE(all.value(QStringLiteral("unicode")).toString(), QStringLiteral("15.1.0"));
    QCOMPARE(textOf(Air::ChatListLine::lineBreaks()),
             textOf(pointsOf(all.value(QStringLiteral("lineBreaks")).toArray())));
    QCOMPARE(textOf(Air::ChatListLine::noWords()),
             textOf(rangesOf(all.value(QStringLiteral("noWords")).toArray())));
    QCOMPARE(textOf(Air::ChatListLine::joining()),
             textOf(rangesOf(all.value(QStringLiteral("joining")).toArray())));
    QCOMPARE(textOf(Air::ChatListLine::direction()),
             textOf(rangesOf(all.value(QStringLiteral("direction")).toArray())));
    QCOMPARE(all.value(QStringLiteral("line")).toArray().size(), 42);
}

void TestAirChatListLine::everyCodePointIsAWordOrNotAsTheVectorsSay()
{
    const QVector<Range> noWords = rangesOf(vectors().value(QStringLiteral("noWords")).toArray());
    QVERIFY(!noWords.isEmpty());
    int differ = 0;
    uint first = 0;
    for (uint point = 0; point <= 0x10FFFF; ++point) {
        if (Air::ChatListLine::isNoWord(point) != inRanges(noWords, point)) {
            if (differ++ == 0) {
                first = point;
            }
        }
    }
    const QString where =
        QStringLiteral("%1 code points differ, the first U+%2").arg(differ).arg(hex(first));
    QVERIFY2(differ == 0, qPrintable(where));
}

void TestAirChatListLine::eachTextHasTheLineOfTheVectors_data()
{
    QTest::addColumn<QJsonObject>("item");
    for (const QJsonValue& value : vectors().value(QStringLiteral("line")).toArray()) {
        const QJsonObject item = value.toObject();
        QTest::newRow(qPrintable(item.value(QStringLiteral("name")).toString())) << item;
    }
}

void TestAirChatListLine::eachTextHasTheLineOfTheVectors()
{
    QFETCH(QJsonObject, item);
    const QString words = Air::ChatListLine::words(item.value(QStringLiteral("text")).toString());
    // JSON's null: the text has no words.
    const QJsonValue line = item.value(QStringLiteral("line"));
    QCOMPARE(words.isNull(), line.isNull());
    QCOMPARE(textOf(words.toUcs4()), textOf(line.toString().toUcs4()));
}

QTEST_GUILESS_MAIN(TestAirChatListLine)
#include "airchatlistline_test.moc"
