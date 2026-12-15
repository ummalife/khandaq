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

// KHANDAQ (MSG-35, docs/MESSAGE-TIME-AND-EDITS.md section 2.5): when a text of a group that waited
// on its author's device was written (02 69), against the `written` cases of
// tools/message-time-edit/time_edit_vectors.json, which every client reads.

#include "src/model/air/airwrittentime.h"
#include "src/model/message.h"

#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QtTest/QtTest>

using namespace Air;

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_TIME_EDIT_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return QJsonObject();
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

QJsonArray writtenCases(const QString& kind)
{
    return vectors()
        .value(QStringLiteral("cases"))
        .toObject()
        .value(QStringLiteral("written"))
        .toObject()
        .value(kind)
        .toArray();
}

qint64 ms(const QJsonValue& value)
{
    return value.isNull() ? 0 : static_cast<qint64>(value.toDouble());
}

QByteArray hex(const QJsonValue& value)
{
    return QByteArray::fromHex(value.toString().toLatin1());
}

const QString dina = QStringLiteral("DDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDDD");
const QString chadi = QStringLiteral("CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC");
constexpr qint64 written2133 = 1797262380000;
} // namespace

class TestAirWrittenTime : public QObject
{
    Q_OBJECT
private slots:
    void theNumbersAreTheContracts();
    void everyPacketIsMadeAndReadAsTheCasesSay();
    void everyDropIsDroppedWithoutAWord();
    void onlyAPacketOfVersionTwoWithItsIdIsOne();
    void aTextOfOursSaysWhenAsTheCasesSay();
    void aTextTakesThePacketAsTheCasesSay();
    void theMomentsOfTheCasesAreTheOnesShown();
    void aPacketBeforeItsTextWaitsAMinuteAndIsForgotten();
    void noMoreThanSixtyFourPacketsWaitInAGroup();
    void aPacketWaitsForTheTextOfItsOwnAuthorOnly();
};

/** The numbers of section 2.5, as the vectors write them. */
void TestAirWrittenTime::theNumbersAreTheContracts()
{
    const QJsonObject numbers = vectors().value(QStringLiteral("written")).toObject();
    QVERIFY2(!numbers.isEmpty(), "tools/message-time-edit/time_edit_vectors.json: written");
    QCOMPARE(ms(numbers.value(QStringLiteral("waitMs"))), WrittenTime::waitMs);
    QCOMPARE(ms(numbers.value(QStringLiteral("holdMs"))), WrittenTime::holdMs);
    QCOMPARE(numbers.value(QStringLiteral("held")).toInt(), WrittenTime::heldMost);
    QCOMPARE(ms(numbers.value(QStringLiteral("oldestMs"))), WrittenTime::oldestMs);
    QCOMPARE(numbers.value(QStringLiteral("length")).toInt(), WrittenTime::length);
}

/** Rule 1: each packet is made byte for byte from its id and time, and read back. */
void TestAirWrittenTime::everyPacketIsMadeAndReadAsTheCasesSay()
{
    const QJsonArray cases = writtenCases(QStringLiteral("packet"));
    QVERIFY2(cases.size() >= 2, "tools/message-time-edit/time_edit_vectors.json: written.packet");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject fields = one.value(QStringLiteral("fields")).toObject();
        const QByteArray id = hex(fields.value(QStringLiteral("anchorId")));
        QCOMPARE(id.size(), 4);
        const quint32 messageId = (static_cast<quint32>(static_cast<quint8>(id.at(0))) << 24)
                                  | (static_cast<quint32>(static_cast<quint8>(id.at(1))) << 16)
                                  | (static_cast<quint32>(static_cast<quint8>(id.at(2))) << 8)
                                  | static_cast<quint32>(static_cast<quint8>(id.at(3)));
        const QByteArray made =
            WrittenTime::packet(messageId, ms(fields.value(QStringLiteral("writtenMs"))));
        QVERIFY2(made == hex(one.value(QStringLiteral("hex"))), qPrintable(name));
        QVERIFY2(WrittenTime::isWritten(made.constData(), static_cast<size_t>(made.size())),
                 qPrintable(name));
        WrittenTime::Written read;
        QVERIFY2(WrittenTime::read(made, &read), qPrintable(name));
        const QJsonObject expect = one.value(QStringLiteral("read")).toObject();
        QVERIFY2(read.wireId == hex(expect.value(QStringLiteral("anchorId"))), qPrintable(name));
        QVERIFY2(read.writtenMs == ms(expect.value(QStringLiteral("writtenMs"))), qPrintable(name));
    }
}

/** Rule 5: a packet of another length, magic, version or id, a bad anchor or no time. */
void TestAirWrittenTime::everyDropIsDroppedWithoutAWord()
{
    const QJsonArray cases = writtenCases(QStringLiteral("drops"));
    QVERIFY2(cases.size() >= 8, "tools/message-time-edit/time_edit_vectors.json: written.drops");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        WrittenTime::Written read;
        read.writtenMs = -1;
        QVERIFY2(!WrittenTime::read(hex(one.value(QStringLiteral("hex"))), &read),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
        QVERIFY2(read.writtenMs == -1 && read.wireId.isEmpty(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
    QVERIFY(!WrittenTime::read(QByteArray(), nullptr));
}

/**
 * The core gives the window every 02 69, of any length, and nothing else (Core::onGroupCustomPacket):
 * an end of auto-delete (02 68) or a packet of version 1 goes on to its own reader.
 */
void TestAirWrittenTime::onlyAPacketOfVersionTwoWithItsIdIsOne()
{
    const QByteArray packet = WrittenTime::packet(0x0A1B2C3D, written2133);
    QVERIFY(WrittenTime::isWritten(packet.constData(), 8));
    QVERIFY(WrittenTime::isWritten(packet.constData(), 47));
    QVERIFY(!WrittenTime::isWritten(packet.constData(), 7));
    QVERIFY(!WrittenTime::isWritten(nullptr, 48));
    for (const char* other : {"66778811343502680A1B2C3D", "66778811343501690A1B2C3D",
                              "66778811343602690A1B2C3D"}) {
        const QByteArray bytes = QByteArray::fromHex(other);
        QVERIFY2(!WrittenTime::isWritten(bytes.constData(), static_cast<size_t>(bytes.size())),
                 other);
    }
}

/** Rule 2: a text of ours that toxcore took more than 10 s after it was written. */
void TestAirWrittenTime::aTextOfOursSaysWhenAsTheCasesSay()
{
    const QJsonArray cases = writtenCases(QStringLiteral("goes"));
    QVERIFY2(cases.size() >= 6, "tools/message-time-edit/time_edit_vectors.json: written.goes");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QJsonObject facts = one.value(QStringLiteral("facts")).toObject();
        const bool goes = WrittenTime::goes(ms(facts.value(QStringLiteral("writtenMs"))),
                                            ms(facts.value(QStringLiteral("wentMs"))));
        QVERIFY2(goes
                     == one.value(QStringLiteral("expect")).toObject().value(QStringLiteral("goes")).toBool(),
                 qPrintable(one.value(QStringLiteral("name")).toString()));
    }
    // A text with no time of its own says nothing.
    QVERIFY(!WrittenTime::goes(0, written2133));
}

/**
 * Rules 3 to 5: whose packet a text takes, and the moment it is dated by then: by the packet's time,
 * never later than it came, on a member's text as this desktop keeps it (the time it came, with the
 * packet's time in Message::sentAt, which shownTime reads for the bubble, the row and a reply).
 */
void TestAirWrittenTime::aTextTakesThePacketAsTheCasesSay()
{
    const QJsonArray cases = writtenCases(QStringLiteral("takes"));
    QVERIFY2(cases.size() >= 8, "tools/message-time-edit/time_edit_vectors.json: written.takes");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject facts = one.value(QStringLiteral("facts")).toObject();
        const QJsonObject expect = one.value(QStringLiteral("expect")).toObject();
        WrittenTime::Text text;
        text.authorKey = facts.value(QStringLiteral("authorKey")).toString();
        text.wireId = hex(facts.value(QStringLiteral("messageId")));
        text.arrivedMs = ms(facts.value(QStringLiteral("arrivedMs")));
        text.sentMs = ms(facts.value(QStringLiteral("sentMs")));
        WrittenTime::Written written;
        written.wireId = hex(facts.value(QStringLiteral("anchorId")));
        written.writtenMs = ms(facts.value(QStringLiteral("writtenMs")));
        const bool taken =
            WrittenTime::takes(text, facts.value(QStringLiteral("fromKey")).toString(), written);
        QVERIFY2(taken == expect.value(QStringLiteral("taken")).toBool(), qPrintable(name));
        const qint64 shown = ms(expect.value(QStringLiteral("shownMs")));
        QVERIFY2(Air::shownTimeMs(false, taken ? written.writtenMs : text.sentMs, text.arrivedMs)
                     == shown,
                 qPrintable(name));
        // A row of the history is kept by its record (ChatHistory::onMessageSynced).
        Message message;
        message.content = QStringLiteral("Salam");
        message.timestamp =
            QDateTime::fromMSecsSinceEpoch(text.sentMs > 0 ? text.sentMs : text.arrivedMs);
        if (taken) {
            message.sentAt = QDateTime::fromMSecsSinceEpoch(written.writtenMs);
        }
        QVERIFY2(shownTime(message).toMSecsSinceEpoch() == shown, qPrintable(name));
    }
}

/** s17 to s21: the moment a text of a group is dated by, with and without its packet. */
void TestAirWrittenTime::theMomentsOfTheCasesAreTheOnesShown()
{
    const QJsonArray cases = writtenCases(QStringLiteral("shown"));
    QVERIFY2(cases.size() >= 5, "tools/message-time-edit/time_edit_vectors.json: written.shown");
    for (const QJsonValue& value : cases) {
        const QJsonObject one = value.toObject();
        const QString name = one.value(QStringLiteral("name")).toString();
        const QJsonObject facts = one.value(QStringLiteral("facts")).toObject();
        const bool ours = facts.value(QStringLiteral("ours")).toBool();
        const qint64 sent = ms(facts.value(QStringLiteral("sentMs")));
        const qint64 arrived = ms(facts.value(QStringLiteral("arrivedMs")));
        const qint64 shown =
            ms(one.value(QStringLiteral("expect")).toObject().value(QStringLiteral("shownMs")));
        QVERIFY2(Air::shownTimeMs(ours, sent, arrived) == shown, qPrintable(name));
        // Ours by when it was written; a member's by when it came, with its packet's time.
        Message message;
        message.content = QStringLiteral("Salam");
        message.timestamp = QDateTime::fromMSecsSinceEpoch(ours ? sent : arrived);
        if (!ours && sent > 0) {
            message.sentAt = QDateTime::fromMSecsSinceEpoch(sent);
        }
        QVERIFY2(shownTime(message).toMSecsSinceEpoch() == shown, qPrintable(name));
    }
}

/**
 * Rule 3: a packet that came before its text waits for it 60 s; the text never comes: it is gone,
 * and nothing is held for it any more.
 */
void TestAirWrittenTime::aPacketBeforeItsTextWaitsAMinuteAndIsForgotten()
{
    const qint64 at = written2133 + 180000;
    WrittenTime::Written written;
    written.wireId = QByteArray::fromHex("0A1B2C3D");
    written.writtenMs = written2133;

    WrittenTime::Waiting waiting;
    waiting.hold(dina, written, at);
    QCOMPARE(waiting.count(at + WrittenTime::holdMs), 1);
    WrittenTime::Written found;
    QVERIFY(waiting.take(dina, written.wireId, at + WrittenTime::holdMs, &found));
    QCOMPARE(found.writtenMs, written2133);
    QCOMPARE(found.wireId, written.wireId);
    QCOMPARE(waiting.count(at + WrittenTime::holdMs), 0);

    waiting.hold(dina, written, at);
    QCOMPARE(waiting.count(at + WrittenTime::holdMs + 1), 0);
    QVERIFY(!waiting.take(dina, written.wireId, at + WrittenTime::holdMs + 1, &found));
}

/** Rule 3: at most 64 a group; the oldest go first, and the memory does not grow. */
void TestAirWrittenTime::noMoreThanSixtyFourPacketsWaitInAGroup()
{
    const qint64 at = written2133 + 180000;
    WrittenTime::Waiting waiting;
    for (quint32 id = 1; id <= 1000; ++id) {
        WrittenTime::Written written;
        written.wireId = QByteArray::fromHex(QByteArray::number(id, 16).rightJustified(8, '0'));
        written.writtenMs = written2133;
        waiting.hold(dina, written, at);
    }
    QCOMPARE(waiting.count(at), WrittenTime::heldMost);
    // The first 936 went; the newest 64 wait.
    QVERIFY(!waiting.take(dina, QByteArray::fromHex("000003A8"), at, nullptr));
    QVERIFY(waiting.take(dina, QByteArray::fromHex("000003A9"), at, nullptr));
    QVERIFY(waiting.take(dina, QByteArray::fromHex("000003E8"), at, nullptr));
    QCOMPARE(waiting.count(at), WrittenTime::heldMost - 2);
    QCOMPARE(waiting.count(at + WrittenTime::holdMs + 1), 0);
}

/** Rule 3: first hand: the packet of another member names nobody's text; the keys in any case. */
void TestAirWrittenTime::aPacketWaitsForTheTextOfItsOwnAuthorOnly()
{
    const qint64 at = written2133 + 180000;
    WrittenTime::Written written;
    written.wireId = QByteArray::fromHex("0A1B2C3D");
    written.writtenMs = written2133;

    WrittenTime::Waiting waiting;
    waiting.hold(chadi, written, at);
    QVERIFY(!waiting.take(dina, written.wireId, at + 1000, nullptr));
    waiting.hold(dina.toLower(), written, at);
    QVERIFY(!waiting.take(dina, QByteArray::fromHex("0A1B2C3E"), at + 1000, nullptr));
    QVERIFY(waiting.take(dina, written.wireId, at + 1000, nullptr));
    // Taken once.
    QVERIFY(!waiting.take(dina, written.wireId, at + 1000, nullptr));
    // No key, or no id of 4 bytes, holds nothing.
    WrittenTime::Written idless = written;
    idless.wireId = QByteArray::fromHex("0A1B2C");
    waiting.hold(dina, idless, at);
    waiting.hold(QString(), written, at);
    QCOMPARE(waiting.count(at + 1000), 1);
}

QTEST_GUILESS_MAIN(TestAirWrittenTime)
#include "airwrittentime_test.moc"
