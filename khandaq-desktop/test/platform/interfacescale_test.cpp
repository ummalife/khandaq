/*
    Copyright © 2026 by The Khandaq Project Contributors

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

#include "src/persistence/paths.h"
#include "src/platform/interfacescale.h"

#include <QDir>
#include <QSettings>
#include <QTemporaryDir>
#include <QtTest/QtTest>

class TestInterfaceScale : public QObject
{
    Q_OBJECT
private slots:
    void offeredSizes();
    void storedSize();
    void settingsFileFollowsPortable();
    void decideWithoutEnvironment();
    void decideFromTheUsersFactor();
    void decideAfterRestart();
    void decideFromAFactorQtIgnores();
    void sizesTheScreenHasRoomFor();
    void screensAtTheirOwnScale();
    void aWindowWithinItsScreen();

private:
    static void writeIni(const QString& path, const QString& group, const QString& key,
                         const QVariant& value);
};

void TestInterfaceScale::writeIni(const QString& path, const QString& group, const QString& key,
                                  const QVariant& value)
{
    QSettings s(path, QSettings::IniFormat);
    s.setIniCodec("UTF-8");
    s.beginGroup(group);
    s.setValue(key, value);
    s.endGroup();
    s.sync();
}

void TestInterfaceScale::offeredSizes()
{
    // KHANDAQ (K5, X-2; docs/PARITY-settings.md "One order, one set of names", Appearance): the presets of the phones
    // from M, and an exact size in steps of 5 % from 100 to 200 %; XS and S, below 100 %, are left out, as Qt 5 draws a
    // window broken at a scale factor below 1.
    const QVector<double> presets{100, 112.5, 125};
    QCOMPARE(InterfaceScale::presets(), presets);
    QCOMPARE(InterfaceScale::least(), 100.0);
    QCOMPARE(InterfaceScale::most(), 200.0);
    QCOMPARE(InterfaceScale::step(), 5.0);
    for (int index = 0; index < presets.size(); ++index) {
        QCOMPARE(InterfaceScale::normalized(presets.at(index)), presets.at(index));
        QCOMPARE(InterfaceScale::presetOf(presets.at(index)), index);
    }
    // Every size offered until 0.2.109 keeps its value: 100 is M, 125 is XL, the rest are exact sizes.
    for (const double kept : {100.0, 110.0, 125.0, 150.0, 175.0, 200.0}) {
        QCOMPARE(InterfaceScale::normalized(kept), kept);
    }
    QCOMPARE(InterfaceScale::presetOf(100), 0);
    QCOMPARE(InterfaceScale::presetOf(125), 2);
    QCOMPARE(InterfaceScale::presetOf(110), -1);
    QCOMPARE(InterfaceScale::presetOf(175), -1);
    // Every step between them too, and a number between steps is the nearest one (a preset on a tie).
    QCOMPARE(InterfaceScale::normalized(130), 130.0);
    QCOMPARE(InterfaceScale::normalized(131), 130.0);
    QCOMPARE(InterfaceScale::normalized(112), 112.5);
    QCOMPARE(InterfaceScale::normalized(199.996), 200.0);
    // Anything out of the range, written by hand into khandaq.ini or by a later version, is the usual size: a size
    // below M too, which a phone's look could carry.
    QCOMPARE(InterfaceScale::normalized(87.5), 100.0);
    QCOMPARE(InterfaceScale::normalized(95), 100.0);
    QCOMPARE(InterfaceScale::normalized(84), 100.0);
    QCOMPARE(InterfaceScale::normalized(0), 100.0);
    QCOMPARE(InterfaceScale::normalized(-125), 100.0);
    QCOMPARE(InterfaceScale::normalized(201), 100.0);
    QCOMPARE(InterfaceScale::normalized(1000), 100.0);
    QCOMPARE(InterfaceScale::normalized(qQNaN()), 100.0);
    QCOMPARE(InterfaceScale::inForce(), 100.0);
    QVERIFY(InterfaceScale::same(112.5, 112.50000001));
    QVERIFY(!InterfaceScale::same(112.5, 115));
}

void TestInterfaceScale::storedSize()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString ini = dir.filePath(QStringLiteral("khandaq.ini"));

    QCOMPARE(InterfaceScale::storedPercent(ini), 100); // no file
    QCOMPARE(InterfaceScale::storedPercent(QString()), 100);

    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("themeMode"), 0);
    QCOMPARE(InterfaceScale::storedPercent(ini), 100); // no size in it

    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 150);
    QCOMPARE(InterfaceScale::storedPercent(ini), 150);

    // KHANDAQ (K5, X-2): a size kept before 0.2.109, a whole number, reads as it was; a preset of today as a decimal.
    for (const int kept : {100, 110, 125, 150, 175, 200}) {
        writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), kept);
        QCOMPARE(InterfaceScale::storedPercent(ini), double(kept));
    }
    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 112.5);
    QCOMPARE(InterfaceScale::storedPercent(ini), 112.5);
    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 87.5);
    QCOMPARE(InterfaceScale::storedPercent(ini), 100.0);
    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 130);
    QCOMPARE(InterfaceScale::storedPercent(ini), 130.0);
    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 300);
    QCOMPARE(InterfaceScale::storedPercent(ini), 100.0);

    writeIni(ini, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), QStringLiteral("big"));
    QCOMPARE(InterfaceScale::storedPercent(ini), 100);

    // The key of another group is not the size.
    QFile::remove(ini);
    writeIni(ini, QStringLiteral("General"), QStringLiteral("interfaceScale"), 175);
    QCOMPARE(InterfaceScale::storedPercent(ini), 100);
}

void TestInterfaceScale::settingsFileFollowsPortable()
{
    QTemporaryDir program;
    QVERIFY(program.isValid());
    const QString system = Paths::systemSettingsDirPath() + QStringLiteral("khandaq.ini");
    QVERIFY(Paths::systemSettingsDirPath().endsWith(QDir::separator()));

    // No khandaq.ini next to the program: the one of the system, as Settings reads it.
    QCOMPARE(InterfaceScale::globalSettingsFile(program.path()), system);
    QVERIFY(!Paths::portableIn(program.path()));

    const QString beside = program.path() + QDir::separator() + QStringLiteral("khandaq.ini");
    writeIni(beside, QStringLiteral("Advanced"), QStringLiteral("makeToxPortable"), false);
    QVERIFY(!Paths::portableIn(program.path()));
    QCOMPARE(InterfaceScale::globalSettingsFile(program.path()), system);

    writeIni(beside, QStringLiteral("Advanced"), QStringLiteral("makeToxPortable"), true);
    QVERIFY(Paths::portableIn(program.path()));
    QCOMPARE(InterfaceScale::globalSettingsFile(program.path()), beside);

    writeIni(beside, QStringLiteral("GUI"), QStringLiteral("interfaceScale"), 175);
    const QString found = InterfaceScale::globalSettingsFile(program.path());
    QCOMPARE(InterfaceScale::storedPercent(found), 175);
}

void TestInterfaceScale::decideWithoutEnvironment()
{
    const InterfaceScale::Environment none;

    const InterfaceScale::Decision usual = InterfaceScale::decide(100, none);
    QVERIFY(!usual.scaleFactorSet);
    QVERIFY(!usual.baseSet);

    const InterfaceScale::Decision larger = InterfaceScale::decide(125, none);
    QVERIFY(larger.scaleFactorSet);
    QCOMPARE(larger.scaleFactor, QByteArrayLiteral("1.25"));
    QVERIFY(larger.baseSet);
    QCOMPARE(larger.base, QByteArrayLiteral("none"));

    QCOMPARE(InterfaceScale::decide(110, none).scaleFactor, QByteArrayLiteral("1.1"));
    QCOMPARE(InterfaceScale::decide(150, none).scaleFactor, QByteArrayLiteral("1.5"));
    QCOMPARE(InterfaceScale::decide(175, none).scaleFactor, QByteArrayLiteral("1.75"));
    QCOMPARE(InterfaceScale::decide(200, none).scaleFactor, QByteArrayLiteral("2"));
    // KHANDAQ (K5, X-2): L, an exact size, and never a factor below 1.
    QCOMPARE(InterfaceScale::decide(112.5, none).scaleFactor, QByteArrayLiteral("1.125"));
    QCOMPARE(InterfaceScale::decide(130, none).scaleFactor, QByteArrayLiteral("1.3"));
    QVERIFY(!InterfaceScale::decide(87.5, none).scaleFactorSet);

    // A size not offered is the usual one.
    const InterfaceScale::Decision unknown = InterfaceScale::decide(300, none);
    QVERIFY(!unknown.scaleFactorSet);
    QVERIFY(!unknown.baseSet);
}

void TestInterfaceScale::decideFromTheUsersFactor()
{
    // QT_SCALE_FACTOR set for every Qt program: the size scales from it, and it stays at 100.
    InterfaceScale::Environment found;
    found.scaleFactorSet = true;
    found.scaleFactor = QByteArrayLiteral("2");

    const InterfaceScale::Decision larger = InterfaceScale::decide(150, found);
    QCOMPARE(larger.scaleFactor, QByteArrayLiteral("3"));
    QVERIFY(larger.baseSet);
    QCOMPARE(larger.base, QByteArrayLiteral("2"));

    const InterfaceScale::Decision usual = InterfaceScale::decide(100, found);
    QVERIFY(usual.scaleFactorSet);
    QCOMPARE(usual.scaleFactor, QByteArrayLiteral("2"));
    QVERIFY(!usual.baseSet);
}

void TestInterfaceScale::decideAfterRestart()
{
    // Started again by a Khandaq at 150% that had no QT_SCALE_FACTOR of its own: its factor is
    // not the base.
    InterfaceScale::Environment fromKhandaq;
    fromKhandaq.scaleFactorSet = true;
    fromKhandaq.scaleFactor = QByteArrayLiteral("1.5");
    fromKhandaq.baseSet = true;
    fromKhandaq.base = QByteArrayLiteral("none");

    const InterfaceScale::Decision smaller = InterfaceScale::decide(125, fromKhandaq);
    QCOMPARE(smaller.scaleFactor, QByteArrayLiteral("1.25"));
    QCOMPARE(smaller.base, QByteArrayLiteral("none"));

    const InterfaceScale::Decision usual = InterfaceScale::decide(100, fromKhandaq);
    QVERIFY(!usual.scaleFactorSet);
    QVERIFY(!usual.baseSet);

    // The Khandaq before had the person's QT_SCALE_FACTOR=2 under its 150%.
    InterfaceScale::Environment overUsers;
    overUsers.scaleFactorSet = true;
    overUsers.scaleFactor = QByteArrayLiteral("3");
    overUsers.baseSet = true;
    overUsers.base = QByteArrayLiteral("2");

    QCOMPARE(InterfaceScale::decide(110, overUsers).scaleFactor, QByteArrayLiteral("2.2"));
    const InterfaceScale::Decision back = InterfaceScale::decide(100, overUsers);
    QVERIFY(back.scaleFactorSet);
    QCOMPARE(back.scaleFactor, QByteArrayLiteral("2"));
    QVERIFY(!back.baseSet);
}

void TestInterfaceScale::decideFromAFactorQtIgnores()
{
    // Qt ignores a QT_SCALE_FACTOR that is not a positive number: the size scales from 1, and the
    // value goes back as it was at 100.
    InterfaceScale::Environment found;
    found.scaleFactorSet = true;
    found.scaleFactor = QByteArrayLiteral("large");

    const InterfaceScale::Decision larger = InterfaceScale::decide(125, found);
    QCOMPARE(larger.scaleFactor, QByteArrayLiteral("1.25"));
    QCOMPARE(larger.base, QByteArrayLiteral("large"));

    const InterfaceScale::Decision usual = InterfaceScale::decide(100, found);
    QCOMPARE(usual.scaleFactor, QByteArrayLiteral("large"));

    found.scaleFactor = QByteArrayLiteral("-1");
    QCOMPARE(InterfaceScale::decide(200, found).scaleFactor, QByteArrayLiteral("2"));
}

void TestInterfaceScale::sizesTheScreenHasRoomFor()
{
    // A laptop at 1366 x 768 with the task bar below, and a window no smaller than 720 x 480.
    const QSize laptop(1366, 728);
    const QSize least(720, 480);
    QVERIFY(InterfaceScale::fits(laptop, least, 100, 100));
    QVERIFY(InterfaceScale::fits(laptop, least, 100, 125));
    QVERIFY(InterfaceScale::fits(laptop, least, 100, 150)); // 720 of 728 high
    QVERIFY(!InterfaceScale::fits(laptop, least, 100, 175));
    QVERIFY(!InterfaceScale::fits(laptop, least, 100, 200));

    // The same screen seen from 150%: fewer pixels, the same answers.
    const QSize fromLarger(910, 485);
    QVERIFY(InterfaceScale::fits(fromLarger, least, 150, 100));
    QVERIFY(InterfaceScale::fits(fromLarger, least, 150, 150));
    QVERIFY(!InterfaceScale::fits(fromLarger, least, 150, 175));

    // Too narrow is as bad as too low.
    QVERIFY(!InterfaceScale::fits(QSize(1000, 2000), least, 100, 150));

    // A size not larger than the one in force, or a screen not known, leaves the choice open.
    QVERIFY(InterfaceScale::fits(QSize(100, 100), least, 200, 110));
    QVERIFY(InterfaceScale::fits(QSize(), least, 100, 200));
    QVERIFY(InterfaceScale::fits(QSize(0, 900), least, 100, 200));
}

void TestInterfaceScale::screensAtTheirOwnScale()
{
    // Qt 5.12 gives a screen its DPI rounded to a whole factor (inbox #27: Windows at 125 % was
    // drawn at 100 %); the correction brings each screen back to its own.
    QCOMPARE(InterfaceScale::screenCorrection(96), 1.0);
    QCOMPARE(InterfaceScale::screenCorrection(120), 1.25);
    QCOMPARE(InterfaceScale::screenCorrection(144), 0.75);
    QCOMPARE(InterfaceScale::screenCorrection(168), 0.875);
    QCOMPARE(InterfaceScale::screenCorrection(192), 1.0);
    QCOMPARE(InterfaceScale::screenCorrection(216), 1.125);
    QCOMPARE(InterfaceScale::screenCorrection(240), 2.5 / 3.0);
    // Nothing below 100 %, which Qt does not scale down, and nothing from a DPI not known.
    QCOMPARE(InterfaceScale::screenCorrection(72), 1.0);
    QCOMPARE(InterfaceScale::screenCorrection(0), 1.0);

    // Only the screens that need it, by the names Qt 5.12 gives them on Windows.
    const QVector<InterfaceScale::ScreenDpi> screens{{QStringLiteral("\\\\.\\DISPLAY1"), 120},
                                                     {QStringLiteral("\\\\.\\DISPLAY2"), 96},
                                                     {QStringLiteral("\\\\.\\DISPLAY3"), 144}};
    QCOMPARE(InterfaceScale::screenFactors(screens),
             QByteArrayLiteral("\\\\.\\DISPLAY1=1.25;\\\\.\\DISPLAY3=0.75"));
    const QVector<InterfaceScale::ScreenDpi> usual{{QStringLiteral("\\\\.\\DISPLAY1"), 96}};
    QCOMPARE(InterfaceScale::screenFactors(usual), QByteArray());
    QCOMPARE(InterfaceScale::screenFactors(QVector<InterfaceScale::ScreenDpi>()), QByteArray());
    const QVector<InterfaceScale::ScreenDpi> unnamed{{QString(), 120}};
    QCOMPARE(InterfaceScale::screenFactors(unnamed), QByteArray());
}

void TestInterfaceScale::aWindowWithinItsScreen()
{
    // A screen of 1920 x 1080 at 125 % with a taskbar of 48: its free area in the pixels of 125 %.
    const QRect available(0, 0, 1536, 826);
    const int titleBar = 32;

    // A window that fits stays as it was.
    const QRect fits(100, 80, 1000, 700);
    QCOMPARE(InterfaceScale::windowWithin(fits, available, titleBar), fits);

    // Left at nearly the whole screen at 100 % (the first frame: the screen less 64 above and below): as large as
    // the room under the title bar, in the screen.
    QCOMPARE(InterfaceScale::windowWithin(QRect(0, 64, 1200, 888), available, titleBar),
             QRect(0, 32, 1200, 794));

    // Larger than the screen both ways: the whole room.
    QCOMPARE(InterfaceScale::windowWithin(QRect(-40, 10, 1900, 1000), available, titleBar),
             QRect(0, 32, 1536, 794));

    // Past the right edge: moved in, not shrunk.
    QCOMPARE(InterfaceScale::windowWithin(QRect(900, 100, 800, 600), available, titleBar),
             QRect(736, 100, 800, 600));

    // A screen to the left of the main one has negative coordinates.
    const QRect leftScreen(-1280, 0, 1280, 984);
    QCOMPARE(InterfaceScale::windowWithin(QRect(-1300, 40, 900, 600), leftScreen, titleBar),
             QRect(-1280, 40, 900, 600));

    // Nothing to fit into, or nothing to fit: as it was.
    QCOMPARE(InterfaceScale::windowWithin(fits, QRect(), titleBar), fits);
    QCOMPARE(InterfaceScale::windowWithin(QRect(), available, titleBar), QRect());
}

QTEST_GUILESS_MAIN(TestInterfaceScale)
#include "interfacescale_test.moc"
