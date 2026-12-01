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

// KHANDAQ (power, 01.12.2026): when the app looks whether nobody is at the computer. The status
// goes away at the threshold of the settings and no more than 15 s past it, never before it, and
// comes back within 5 s of the person, however they come and go (Widget::onUserAwayCheck).

#include "src/model/air/airautoaway.h"

#include <QtTest/QtTest>

#include <algorithm>
#include <random>
#include <vector>

using Air::AutoAway::longestMs;
using Air::AutoAway::nextLookMs;
using Air::AutoAway::returnMs;
using Air::AutoAway::shortestMs;

namespace {
constexpr quint32 minute = 60 * 1000;

/** A person who touches the computer at given times, and the app that looks as nextLookMs says. */
struct Desk
{
    explicit Desk(quint32 thresholdMs_)
        : thresholdMs{thresholdMs_}
    {
    }

    quint32 idleAt(qint64 at) const
    {
        const auto after = std::upper_bound(touches.begin(), touches.end(), at);
        return static_cast<quint32>(after == touches.begin() ? at : at - *(after - 1));
    }

    /** Looks from 0 to end, as Widget::onUserAwayCheck does, a timer up to 5 % off at each. */
    void run(qint64 end)
    {
        std::mt19937 random(20261201);
        std::uniform_real_distribution<double> coarse(0.95, 1.05);
        bool away = false;
        qint64 at = 1000;
        while (at <= end) {
            ++looks;
            const quint32 idle = idleAt(at);
            const bool awayNow = thresholdMs != 0 && idle >= thresholdMs;
            if (!away && awayNow) {
                away = true;
                wentAway.push_back(at);
                idleThen.push_back(idle);
            } else if (away && !awayNow) {
                away = false;
                cameBack.push_back(at);
            }
            at += static_cast<qint64>(nextLookMs(thresholdMs, idle, away) * coarse(random));
        }
    }

    const quint32 thresholdMs;
    /** In order. */
    std::vector<qint64> touches;
    int looks = 0;
    std::vector<qint64> wentAway;
    std::vector<quint32> idleThen;
    std::vector<qint64> cameBack;
};
} // namespace

class TestAirAutoAway : public QObject
{
    Q_OBJECT
private slots:
    void theNextLook_data();
    void theNextLook();
    void theStatusFollowsThePerson_data();
    void theStatusFollowsThePerson();
    void neverAway();
    void aPersonAtTheComputerCostsFewLooks();
};

void TestAirAutoAway::theNextLook_data()
{
    QTest::addColumn<quint32>("threshold");
    QTest::addColumn<quint32>("idle");
    QTest::addColumn<bool>("away");
    QTest::addColumn<int>("next");
    QTest::newRow("off") << 0u << 0u << false << longestMs;
    QTest::newRow("off, idle for long") << 0u << 900000u << false << longestMs;
    QTest::newRow("just touched") << 5 * minute << 0u << false << longestMs;
    QTest::newRow("16 s to go") << 5 * minute << 5 * minute - 16000 << false << longestMs;
    QTest::newRow("7 s to go") << 5 * minute << 5 * minute - 7000 << false << 7000;
    QTest::newRow("a moment to go") << 5 * minute << 5 * minute - 1 << false << shortestMs;
    QTest::newRow("there, not taken") << 5 * minute << 5 * minute << false << shortestMs;
    QTest::newRow("away") << 5 * minute << 5 * minute << true << returnMs;
    QTest::newRow("away for hours") << 5 * minute << 600 * minute << true << returnMs;
    QTest::newRow("away, then switched off") << 0u << 600 * minute << true << returnMs;
    QTest::newRow("the longest of the settings") << 0xffffffffu << 0u << false << longestMs;
}

void TestAirAutoAway::theNextLook()
{
    QFETCH(quint32, threshold);
    QFETCH(quint32, idle);
    QFETCH(bool, away);
    QFETCH(int, next);
    QCOMPARE(nextLookMs(threshold, idle, away), next);
}

void TestAirAutoAway::theStatusFollowsThePerson_data()
{
    QTest::addColumn<quint32>("threshold");
    QTest::newRow("1 min") << 1 * minute;
    QTest::newRow("5 min") << 5 * minute;
    QTest::newRow("10 min") << 10 * minute;
    QTest::newRow("60 min") << 60 * minute;
}

void TestAirAutoAway::theStatusFollowsThePerson()
{
    QFETCH(quint32, threshold);
    // 400 times they work for a while and leave for a while, at any moment of the timer.
    Desk desk(threshold);
    std::mt19937 random(7);
    std::uniform_int_distribution<int> worked(0, 5 * static_cast<int>(minute));
    std::uniform_int_distribution<int> gone(static_cast<int>(threshold) + 2 * longestMs,
                                            3 * static_cast<int>(threshold) + 10 * longestMs);
    qint64 at = 0;
    std::vector<qint64> left;
    std::vector<qint64> back;
    for (int round = 0; round < 400; ++round) {
        const qint64 until = at + worked(random);
        for (; at <= until; at += 900) {
            desk.touches.push_back(at);
        }
        left.push_back(desk.touches.back());
        at += gone(random);
        desk.touches.push_back(at);
        back.push_back(at);
    }
    desk.run(at + 10 * returnMs);
    QCOMPARE(desk.wentAway.size(), left.size());
    QCOMPARE(desk.cameBack.size(), back.size());
    for (size_t i = 0; i < left.size(); ++i) {
        QVERIFY(desk.idleThen[i] >= threshold);
        QVERIFY(desk.wentAway[i] - left[i] <= static_cast<qint64>(threshold) + longestMs);
        QVERIFY(desk.cameBack[i] - back[i] >= 0);
        // The timer may be 5 % late.
        QVERIFY(desk.cameBack[i] - back[i] <= returnMs + returnMs / 20 + 1);
    }
}

void TestAirAutoAway::neverAway()
{
    Desk desk(0);
    desk.run(10 * 60 * static_cast<qint64>(minute));
    QVERIFY(desk.wentAway.empty());
}

void TestAirAutoAway::aPersonAtTheComputerCostsFewLooks()
{
    Desk desk(5 * minute);
    const qint64 hour = 60 * static_cast<qint64>(minute);
    for (qint64 at = 0; at <= hour; at += 10000) {
        desk.touches.push_back(at);
    }
    desk.run(hour);
    QVERIFY(desk.wentAway.empty());
    // 3600 before: one a second.
    QVERIFY2(desk.looks <= 260, qPrintable(QString::number(desk.looks)));
}

QTEST_GUILESS_MAIN(TestAirAutoAway)
#include "airautoaway_test.moc"
