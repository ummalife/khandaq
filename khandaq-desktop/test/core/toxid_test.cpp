/*
    Copyright © 2017-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/core/toxid.h"

#include <QtTest/QtTest>
#include <QString>
#include <ctime>

const QString corrupted =
    QStringLiteral("A369865720756105C324F27C20093F26BEEB2655F803977D5C2EB6B408B8E404AFC201CC15D2");
const QString testToxId =
    QStringLiteral("A369865720756105C324F27C20093F26BEEB2655F803977D5C2EB6B408B8E404AFC201CC15D1");
/** An ID whose check holds but whose key toxcore refuses: its last byte is 0xD3. */
const QString refusedKey =
    QStringLiteral("56A1ADE4B65B86BCD51CC73E2CD4E542179F47959FE3E0E21B4B0ACDADE518D3914537A33D4B");
const QString newNoSpam =
    QStringLiteral("A369865720756105C324F27C20093F26BEEB2655F803977D5C2EB6B408B8E40476ECD68C1BBF");
const QString echoToxId =
    QStringLiteral("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39218F515C39A6");

class TestToxId : public QObject
{
    Q_OBJECT
private slots:
    void toStringTest();
    void equalTest();
    void notEqualTest();
    void clearTest();
    void copyTest();
    void validationTest();
    void aKeyToxcoreRefusesIsNoKey();
};

void TestToxId::toStringTest()
{
    ToxId toxId(testToxId);
    QVERIFY(testToxId == toxId.toString());
}

void TestToxId::equalTest()
{
    ToxId toxId1(testToxId);
    ToxId toxId2(newNoSpam);
    QVERIFY(toxId1 == toxId2);
    QVERIFY(!(toxId1 != toxId2));
}

void TestToxId::notEqualTest()
{
    ToxId toxId1(testToxId);
    ToxId toxId2(echoToxId);
    QVERIFY(toxId1 != toxId2);
}

void TestToxId::clearTest()
{
    ToxId empty;
    ToxId test(testToxId);
    QVERIFY(empty != test);
    test.clear();
    QVERIFY(empty == test);
}

void TestToxId::copyTest()
{
    ToxId src(testToxId);
    ToxId copy = src;
    QVERIFY(copy == src);
}

void TestToxId::validationTest()
{
    QVERIFY(ToxId(testToxId).isValid());
    QVERIFY(ToxId(newNoSpam).isValid());
    QVERIFY(!ToxId(corrupted).isValid());
}

/**
 * toxcore takes a key whose last byte is under 0x80 (crypto_core.c, public_key_valid) and refuses a
 * request to any other as a failed checksum, also when the check of the ID holds (docs/PARITY.md
 * CNT-13).
 */
void TestToxId::aKeyToxcoreRefusesIsNoKey()
{
    QVERIFY(ToxId(testToxId).hasUsableKey());
    QVERIFY(ToxId(refusedKey).isValid());
    QVERIFY(!ToxId(refusedKey).hasUsableKey());
    // The bit at its edge: 0x80 is refused, 0x7F is a key.
    const QString start = refusedKey.left(62);
    QVERIFY(!ToxId(start + QStringLiteral("80914537A33D18")).hasUsableKey());
    QVERIFY(ToxId(start + QStringLiteral("7F914537A33DE7")).hasUsableKey());
    QVERIFY(ToxId(start + QStringLiteral("7F914537A33DE7")).isValid());
    QVERIFY(!ToxId().hasUsableKey());
}

QTEST_GUILESS_MAIN(TestToxId)
#include "toxid_test.moc"
