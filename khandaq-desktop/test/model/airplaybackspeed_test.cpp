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

#include "src/model/air/airplaybackspeed.h"

#include <QtTest/QtTest>

namespace Speed = Air::PlaybackSpeed;

class TestAirPlaybackSpeed : public QObject
{
    Q_OBJECT
private slots:
    void aPressGoesThroughTheSpeedsInTheirOrder();
    void aStoredValueThatIsNoStepIsTheNormalSpeed();
    void theButtonSaysTheSpeedInLatinFiguresWithADot();
    void aNoteMovesSpeedTimesAsFastAsTheClock();
};

void TestAirPlaybackSpeed::aPressGoesThroughTheSpeedsInTheirOrder()
{
    // 1x, 1.25x, 1.5x, 2x and back to 1x, as the owner asked (30.11.2026).
    QCOMPARE(Speed::next(100), 125);
    QCOMPARE(Speed::next(125), 150);
    QCOMPARE(Speed::next(150), 200);
    QCOMPARE(Speed::next(200), 100);
    int speed = Speed::normal;
    for (int press = 0; press < 4; ++press) {
        speed = Speed::next(speed);
    }
    QCOMPARE(speed, Speed::normal);
    // A speed that is no step goes back to the first.
    QCOMPARE(Speed::next(175), 100);
    QCOMPARE(Speed::next(0), 100);
}

void TestAirPlaybackSpeed::aStoredValueThatIsNoStepIsTheNormalSpeed()
{
    for (const int step : Speed::steps) {
        QCOMPARE(Speed::valid(step), step);
    }
    QCOMPARE(Speed::valid(0), 100);
    QCOMPARE(Speed::valid(-125), 100);
    QCOMPARE(Speed::valid(300), 100);
    QCOMPARE(Speed::valid(126), 100);
    QCOMPARE(Speed::factor(125), 1.25);
    QCOMPARE(Speed::factor(200), 2.0);
    QCOMPARE(Speed::factor(42), 1.0);
}

void TestAirPlaybackSpeed::theButtonSaysTheSpeedInLatinFiguresWithADot()
{
    QCOMPARE(Speed::label(100), QStringLiteral("1x"));
    QCOMPARE(Speed::label(125), QStringLiteral("1.25x"));
    QCOMPARE(Speed::label(150), QStringLiteral("1.5x"));
    QCOMPARE(Speed::label(200), QStringLiteral("2x"));
    // The same in Russian and in Arabic: no comma, no Arabic-Indic figures.
    const QLocale before;
    for (const QLocale::Language language : {QLocale::Russian, QLocale::Arabic}) {
        QLocale::setDefault(QLocale(language));
        QCOMPARE(Speed::number(125), QStringLiteral("1.25"));
        QCOMPARE(Speed::label(150), QStringLiteral("1.5x"));
    }
    QLocale::setDefault(before);
}

void TestAirPlaybackSpeed::aNoteMovesSpeedTimesAsFastAsTheClock()
{
    QCOMPARE(Speed::sourceMs(1000, 100), qint64{1000});
    QCOMPARE(Speed::sourceMs(1000, 125), qint64{1250});
    QCOMPARE(Speed::sourceMs(1000, 150), qint64{1500});
    QCOMPARE(Speed::sourceMs(1000, 200), qint64{2000});
    QCOMPARE(Speed::sourceMs(0, 200), qint64{0});
    // An hour at 1.25x: no overflow, no rounding that grows.
    QCOMPARE(Speed::sourceMs(3600000, 125), qint64{4500000});
}

QTEST_GUILESS_MAIN(TestAirPlaybackSpeed)
#include "airplaybackspeed_test.moc"
