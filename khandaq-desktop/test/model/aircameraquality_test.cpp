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

// KHANDAQ (task 55, docs/DESIGN-call-quality.md section 8): Camera quality, HD or Full HD, what
// Settings keeps of it and what a call takes of it.

#include "src/model/air/aircameraquality.h"

#include <QtTest/QtTest>

namespace {
using Air::CameraQuality::Choice;

QString nameOf(Choice choice)
{
    return choice == Choice::FullHd ? QStringLiteral("Full HD") : QStringLiteral("HD");
}
} // namespace

class TestAirCameraQuality : public QObject
{
    Q_OBJECT
private slots:
    void settingsKeepHdOrFullHdAsTheIosClientDoes();
    void aCallClimbsToTheLinesAndTheRateOfItsQuality();
    void fullHdActsOnlyOnACameraOf1080Lines();
};

void TestAirCameraQuality::settingsKeepHdOrFullHdAsTheIosClientDoes()
{
    using Air::CameraQuality::fromKey;
    QCOMPARE(Air::CameraQuality::key(Choice::Hd), QStringLiteral("hd"));
    QCOMPARE(Air::CameraQuality::key(Choice::FullHd), QStringLiteral("fullhd"));
    QCOMPARE(nameOf(fromKey(QStringLiteral("fullhd"))), QStringLiteral("Full HD"));
    QCOMPARE(nameOf(fromKey(QStringLiteral("hd"))), QStringLiteral("HD"));
    // Nothing kept, or what this version does not know, is HD.
    QCOMPARE(nameOf(fromKey(QString())), QStringLiteral("HD"));
    QCOMPARE(nameOf(fromKey(QStringLiteral("standard"))), QStringLiteral("HD"));
    QCOMPARE(nameOf(fromKey(QStringLiteral("FullHD"))), QStringLiteral("HD"));
}

void TestAirCameraQuality::aCallClimbsToTheLinesAndTheRateOfItsQuality()
{
    QCOMPARE(Air::CameraQuality::callLines(Choice::Hd), 720);
    QCOMPARE(Air::CameraQuality::callLines(Choice::FullHd), 1080);
    // The ceilings of the desktop, as those of the phones (section 8).
    QCOMPARE(Air::CameraQuality::callCeilingKbps(Choice::Hd), 2000);
    QCOMPARE(Air::CameraQuality::callCeilingKbps(Choice::FullHd), 4000);
}

void TestAirCameraQuality::fullHdActsOnlyOnACameraOf1080Lines()
{
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::FullHd, 1080)), QStringLiteral("Full HD"));
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::FullHd, 1440)), QStringLiteral("Full HD"));
    // A camera that cannot give Full HD sends as in HD, at the ceiling of HD.
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::FullHd, 1079)), QStringLiteral("HD"));
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::FullHd, 720)), QStringLiteral("HD"));
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::FullHd, 0)), QStringLiteral("HD"));
    QCOMPARE(nameOf(Air::CameraQuality::acting(Choice::Hd, 1080)), QStringLiteral("HD"));
}

QTEST_GUILESS_MAIN(TestAirCameraQuality)
#include "aircameraquality_test.moc"
