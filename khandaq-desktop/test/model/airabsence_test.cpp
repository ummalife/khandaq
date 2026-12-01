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
// the screen (Air::absenceLineOf). The letters are those of the cases the clients share, as in
// AirAbsenceTest of Android; the cases of the view itself are in chatdisplayorder_test.

#include "src/model/air/airabsence.h"

#include <QtTest/QtTest>

using namespace Air;

namespace {

constexpr qint64 second = 1000;
/** When the window went off the screen: the entries 0 to 9 were in the log. */
constexpr qint64 leaving = 1700000000000;
constexpr qint64 firstToCome = 10;
/** When the window was back. */
constexpr qint64 back = leaving + 3600 * second;

Absence absenceOf(bool atEnd)
{
    Absence absence;
    absence.nextArrival = firstToCome;
    absence.leftMs = leaving;
    absence.atEnd = atEnd;
    absence.backMs = back;
    return absence;
}

/** The same, of a client that was cut off as the window was back. */
Absence cutOffAbsence()
{
    Absence absence = absenceOf(true);
    absence.catchesUp = true;
    return absence;
}

AbsenceEntry theirs(qint64 arrival, qint64 dateMs)
{
    AbsenceEntry entry;
    entry.arrival = arrival;
    entry.dateMs = dateMs;
    entry.counts = true;
    entry.entry = arrival;
    return entry;
}

/** Ours, a service row, or one the log does not show. */
AbsenceEntry notCounted(qint64 arrival, qint64 dateMs)
{
    AbsenceEntry entry = theirs(arrival, dateMs);
    entry.counts = false;
    return entry;
}

AbsenceEntry albumItem(qint64 arrival, qint64 dateMs, qint64 album)
{
    AbsenceEntry entry = theirs(arrival, dateMs);
    entry.entry = album;
    return entry;
}

/** Entries of others, a second apart from a second after the leaving. */
QVector<AbsenceEntry> came(int count)
{
    QVector<AbsenceEntry> shown;
    for (int i = 0; i < count; ++i) {
        shown.append(theirs(firstToCome + i, leaving + (i + 1) * second));
    }
    return shown;
}

} // namespace

class TestAirAbsence : public QObject
{
    Q_OBJECT

private slots:
    void vectorA_atTheEndTheViewGoesToTheFirstThatCame();
    void vectorB_furtherUpTheLineStandsAndTheViewStays();
    void vectorD_oursFromAnotherDeviceMakeNoLine();
    void vectorE_anAlbumCountsOnce();
    void vectorE_anAlbumBegunBeforeTheLeavingCarriesTheLine();
    void vectorF_aSecondAbsenceCountsFromItsOwnLeaving();
    void vectorH_nothingCame();
    void vectorK_backTwiceWithNothingBetween();
    void vectorL_aRowDatedBeforeTheLeavingCarriesNoLine();
    void vectorM_onlyRowsDatedBeforeTheLeavingMakeNoLine();
    void vectorN_whatWasMissedComesOnceTheWindowIsBack();
    void vectorO_halfAMinuteLaterItIsSeenAsItComes();
    void vectorP_soItIsOnceThePersonIsAtWork();
    void whatComesToAClientNeverCutOffIsSeenAsItComes();
    void vectorQ_aClockBehindOfTheSenderCountsByTheReceipt();
    void vectorR1_aRelayedRowWrittenBeforeTheLeavingMakesNoLine();
    void vectorR2_aPrivateMessageWrittenBeforeTheLeavingMakesTheLine();
    void theFirstAsShownCarriesTheLineWhateverCameFirst();
    void whatIsNotCountedCarriesNoLine();
    void anEntryIsWrittenAMomentBeforeTheLeavingIsNoted();
};

void TestAirAbsence::vectorA_atTheEndTheViewGoesToTheFirstThatCame()
{
    const AbsenceLine line = absenceLineOf(came(3), absenceOf(true), back);
    QCOMPARE(line.count, 3);
    QCOMPARE(line.entry, firstToCome);
    QVERIFY(line.moves);
}

void TestAirAbsence::vectorB_furtherUpTheLineStandsAndTheViewStays()
{
    const AbsenceLine line = absenceLineOf(came(3), absenceOf(false), back);
    QCOMPARE(line.count, 3);
    QCOMPARE(line.entry, firstToCome);
    QVERIFY(!line.moves);
}

void TestAirAbsence::vectorD_oursFromAnotherDeviceMakeNoLine()
{
    const QVector<AbsenceEntry> shown{notCounted(firstToCome, leaving + second)};
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 0);
    QVERIFY(!line.moves);
}

void TestAirAbsence::vectorE_anAlbumCountsOnce()
{
    QVector<AbsenceEntry> shown = came(3);
    const qint64 album = firstToCome + 3;
    for (int i = 0; i < 4; ++i) {
        shown.append(albumItem(album + i, leaving + (4 + i) * second, album));
    }
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 4);
    QCOMPARE(line.entry, firstToCome);

    // The album first: the line stands over it, whole.
    const QVector<AbsenceEntry> albumFirst{
        albumItem(firstToCome, leaving + second, firstToCome),
        albumItem(firstToCome + 1, leaving + second, firstToCome),
        theirs(firstToCome + 2, leaving + 2 * second),
    };
    const AbsenceLine over = absenceLineOf(albumFirst, absenceOf(true), back);
    QCOMPARE(over.count, 2);
    QCOMPARE(over.entry, firstToCome);
}

/** Its first items were seen, the rest came meanwhile: as a chat that opens, over the album. */
void TestAirAbsence::vectorE_anAlbumBegunBeforeTheLeavingCarriesTheLine()
{
    const qint64 album = firstToCome - 1;
    const QVector<AbsenceEntry> shown{
        albumItem(album, leaving - second, album),
        albumItem(firstToCome, leaving + second, album),
        theirs(firstToCome + 1, leaving + 2 * second),
    };
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 2);
    QCOMPARE(line.entry, album);
}

void TestAirAbsence::vectorF_aSecondAbsenceCountsFromItsOwnLeaving()
{
    const QVector<AbsenceEntry> shown = came(3);
    Absence again = absenceOf(true);
    again.nextArrival = firstToCome + 1;
    again.leftMs = shown[0].dateMs + 1;
    const AbsenceLine line = absenceLineOf(shown, again, back);
    QCOMPARE(line.count, 2);
    QCOMPARE(line.entry, firstToCome + 1);
    QVERIFY(line.moves);
}

void TestAirAbsence::vectorH_nothingCame()
{
    const AbsenceLine line = absenceLineOf(QVector<AbsenceEntry>(), absenceOf(true), back);
    QCOMPARE(line.count, 0);
    QVERIFY(!line.moves);
}

void TestAirAbsence::vectorK_backTwiceWithNothingBetween()
{
    const QVector<AbsenceEntry> shown = came(3);
    Absence again = absenceOf(true);
    again.nextArrival = firstToCome + 3;
    again.leftMs = shown[2].dateMs + 1;
    const AbsenceLine line = absenceLineOf(shown, again, back);
    QCOMPARE(line.count, 0);
    QVERIFY(!line.moves);
}

void TestAirAbsence::vectorL_aRowDatedBeforeTheLeavingCarriesNoLine()
{
    const QVector<AbsenceEntry> shown{
        theirs(firstToCome + 1, leaving - 3600 * second),
        theirs(firstToCome, leaving + second),
    };
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 1);
    QCOMPARE(line.entry, firstToCome);
    QVERIFY(line.moves);
}

void TestAirAbsence::vectorM_onlyRowsDatedBeforeTheLeavingMakeNoLine()
{
    const QVector<AbsenceEntry> shown{
        theirs(firstToCome, leaving - 3600 * second),
        theirs(firstToCome + 1, leaving - 1800 * second),
    };
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 0);
    QVERIFY(!line.moves);
}

void TestAirAbsence::vectorN_whatWasMissedComesOnceTheWindowIsBack()
{
    const qint64 now = back + 29 * second;
    const Absence absence = cutOffAbsence();
    QVERIFY(absenceGoesOn(absence, now));
    const AbsenceLine line =
        absenceLineOf(QVector<AbsenceEntry>{theirs(firstToCome, now)}, absence, now);
    QCOMPARE(line.count, 1);
    QCOMPARE(line.entry, firstToCome);
    QVERIFY(line.moves);

    // Of a row relayed then, its own time decides, as at the return.
    const QVector<AbsenceEntry> relayed{theirs(firstToCome, leaving - 600 * second)};
    QCOMPARE(absenceLineOf(relayed, absence, now).count, 0);
}

void TestAirAbsence::vectorO_halfAMinuteLaterItIsSeenAsItComes()
{
    const qint64 now = back + 31 * second;
    const Absence absence = cutOffAbsence();
    QVERIFY(absenceGoesOn(absence, back + absenceCatchUpMs));
    QVERIFY(!absenceGoesOn(absence, now));
    const QVector<AbsenceEntry> shown{theirs(firstToCome, now)};
    QCOMPARE(absenceLineOf(shown, absence, now).count, 0);
}

void TestAirAbsence::vectorP_soItIsOnceThePersonIsAtWork()
{
    const qint64 now = back + 10 * second;
    Absence absence = cutOffAbsence();
    const QVector<AbsenceEntry> shown{theirs(firstToCome, now)};
    QCOMPARE(absenceLineOf(shown, absence, now).count, 1);
    absence.touched = true;
    QVERIFY(!absenceGoesOn(absence, now));
    QCOMPARE(absenceLineOf(shown, absence, now).count, 0);
}

/** Online all along, it has missed nothing: what comes now was written now. */
void TestAirAbsence::whatComesToAClientNeverCutOffIsSeenAsItComes()
{
    const qint64 now = back + second;
    const QVector<AbsenceEntry> shown{theirs(firstToCome, now)};
    QVERIFY(!absenceGoesOn(absenceOf(true), now));
    QCOMPARE(absenceLineOf(shown, absenceOf(true), now).count, 0);
}

/** The date is the receipt (MessageProcessor), in a group and with one person. */
void TestAirAbsence::vectorQ_aClockBehindOfTheSenderCountsByTheReceipt()
{
    const qint64 writtenByTheirClock = leaving + 10 * second - 300 * second;
    const qint64 receipt = leaving + 10 * second;
    QVERIFY(writtenByTheirClock < leaving);
    const AbsenceLine line =
        absenceLineOf(QVector<AbsenceEntry>{theirs(firstToCome, receipt)}, absenceOf(true), back);
    QCOMPARE(line.count, 1);
    QCOMPARE(line.entry, firstToCome);
    QVERIFY(line.moves);
}

/** Connected again while the window was away: the history of the group keeps its times. */
void TestAirAbsence::vectorR1_aRelayedRowWrittenBeforeTheLeavingMakesNoLine()
{
    const QVector<AbsenceEntry> shown{theirs(firstToCome, leaving - 600 * second)};
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 0);
    QVERIFY(!line.moves);
}

/** Written while we were offline, received while the window was away: nobody has seen it. */
void TestAirAbsence::vectorR2_aPrivateMessageWrittenBeforeTheLeavingMakesTheLine()
{
    const qint64 receipt = leaving + 5 * second;
    const AbsenceLine line =
        absenceLineOf(QVector<AbsenceEntry>{theirs(firstToCome, receipt)}, absenceOf(true), back);
    QCOMPARE(line.count, 1);
    QCOMPARE(line.entry, firstToCome);
}

/** A row relayed after a live one, written since the leaving and before it, stands first. */
void TestAirAbsence::theFirstAsShownCarriesTheLineWhateverCameFirst()
{
    const QVector<AbsenceEntry> shown{
        theirs(firstToCome + 1, leaving + 5 * second),
        theirs(firstToCome, leaving + 20 * second),
    };
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 2);
    QCOMPARE(line.entry, firstToCome + 1);
}

void TestAirAbsence::whatIsNotCountedCarriesNoLine()
{
    const QVector<AbsenceEntry> shown{
        theirs(firstToCome - 1, leaving + second),
        notCounted(firstToCome, leaving + second),
        theirs(firstToCome + 1, leaving + 2 * second),
        notCounted(firstToCome + 2, leaving + 3 * second),
    };
    const AbsenceLine line = absenceLineOf(shown, absenceOf(true), back);
    QCOMPARE(line.count, 1);
    QCOMPARE(line.entry, firstToCome + 1);
}

void TestAirAbsence::anEntryIsWrittenAMomentBeforeTheLeavingIsNoted()
{
    const QVector<AbsenceEntry> within{theirs(firstToCome, leaving - absenceSlackMs)};
    QCOMPARE(absenceLineOf(within, absenceOf(true), back).count, 1);
    const QVector<AbsenceEntry> before{theirs(firstToCome, leaving - absenceSlackMs - 1)};
    QCOMPARE(absenceLineOf(before, absenceOf(true), back).count, 0);
}

QTEST_GUILESS_MAIN(TestAirAbsence)
#include "airabsence_test.moc"
