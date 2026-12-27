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

#include "src/model/air/airgroupfilestop.h"

#include <QtTest/QtTest>

using namespace Air::GroupFileStop;

class TestAirGroupFileStop : public QObject
{
    Q_OBJECT
private slots:
    void anOfferOfAFileStoppedHereMakesNoEntry();
    void aFileStoppedHereThatCameWholeIsNotKept();
    void aFileStoppedHereAsItWasWrittenGoesAndItsEntryStaysStopped();
    void whatOfAFileNotStoppedHereGoesAsItCame();
};

/**
 * KHANDAQ (MED-18): the BEGIN of a file stopped here that the core handed on before the stop, at
 * once or in its turn, and the wait for a tap it asked, reach the window after the stop: they make
 * no entry, whether the history shows the file or not.
 */
void TestAirGroupFileStop::anOfferOfAFileStoppedHereMakesNoEntry()
{
    QCOMPARE(step(Reached::Offer, true), Step::Dropped);
}

/** The file whole, in one packet or put together before the stop: no entry, and its bytes go. */
void TestAirGroupFileStop::aFileStoppedHereThatCameWholeIsNotKept()
{
    QCOMPARE(step(Reached::Whole, true), Step::Dropped);
}

/**
 * One stopped while it was written: the file written goes, and its entry stays as the stop left it
 * instead of Ready.
 */
void TestAirGroupFileStop::aFileStoppedHereAsItWasWrittenGoesAndItsEntryStaysStopped()
{
    QCOMPARE(step(Reached::Written, true), Step::Removed);
}

/** What stays: of a file not stopped here, or asked for again since, all goes as it came. */
void TestAirGroupFileStop::whatOfAFileNotStoppedHereGoesAsItCame()
{
    QCOMPARE(step(Reached::Offer, false), Step::Goes);
    QCOMPARE(step(Reached::Whole, false), Step::Goes);
    QCOMPARE(step(Reached::Written, false), Step::Goes);
}

QTEST_GUILESS_MAIN(TestAirGroupFileStop)
#include "airgroupfilestop_test.moc"
