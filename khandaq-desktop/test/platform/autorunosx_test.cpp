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

// KHANDAQ (task 19C, SYS-03): the start with the Mac opens the current profile, as the start with Windows and Linux
// does (-p), and an agent of an older version is brought to it once. Every launch agent here is written in a
// temporary folder, never in ~/Library/LaunchAgents.

#include "src/platform/autorun.h"

#include <QFile>
#include <QSettings>
#include <QStringList>
#include <QTemporaryDir>
#include <QtTest/QtTest>

namespace {
const QString program = QStringLiteral("/Applications/Example.app/Contents/MacOS/khandaq");
const QString label = QStringLiteral("org.khandaq.messenger.autorun");

/** An agent as an older version wrote it: the program alone, no arguments. */
void writeOldAgent(const QString& file, const QString& agentLabel, const QString& agentProgram, bool on)
{
    QSettings agent(file, QSettings::NativeFormat);
    agent.setValue(QStringLiteral("Label"), agentLabel);
    agent.setValue(QStringLiteral("Program"), agentProgram);
    agent.setValue(QStringLiteral("RunAtLoad"), on);
    agent.sync();
}

QStringList argumentsOf(const QString& file)
{
    const QSettings agent(file, QSettings::NativeFormat);
    return agent.value(QStringLiteral("ProgramArguments")).toStringList();
}
} // namespace

class TestAutorunOsx : public QObject
{
    Q_OBJECT
private slots:
    void theAgentStartsTheProgramWithTheCurrentProfile();
    void withNoCurrentProfileItStartsTheProgramAlone();
    void turningItOffKeepsTheAgentAndStopsTheStart();
    void anOldAgentOfOursNamesTheProfileOnce();
    void anyOtherAgentIsLeftAsItIs();
};

void TestAutorunOsx::theAgentStartsTheProgramWithTheCurrentProfile()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString file = dir.filePath(QStringLiteral("org.khandaq.messenger.autorun.plist"));
    QVERIFY(Platform::writeLaunchAgent(file, program, QStringLiteral("Profile one"), true));

    QSettings agent(file, QSettings::NativeFormat);
    QCOMPARE(agent.value(QStringLiteral("Label")).toString(), QStringLiteral("org.khandaq.messenger.autorun"));
    QCOMPARE(agent.value(QStringLiteral("Program")).toString(), program);
    QCOMPARE(agent.value(QStringLiteral("ProgramArguments")).toStringList(),
             QStringList({program, QStringLiteral("-p"), QStringLiteral("Profile one")}));
    QCOMPARE(agent.value(QStringLiteral("RunAtLoad")).toBool(), true);
}

void TestAutorunOsx::withNoCurrentProfileItStartsTheProgramAlone()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString file = dir.filePath(QStringLiteral("agent.plist"));
    QVERIFY(Platform::writeLaunchAgent(file, program, QString(), true));

    QSettings agent(file, QSettings::NativeFormat);
    QCOMPARE(agent.value(QStringLiteral("ProgramArguments")).toStringList(), QStringList({program}));
}

void TestAutorunOsx::turningItOffKeepsTheAgentAndStopsTheStart()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString file = dir.filePath(QStringLiteral("agent.plist"));
    QVERIFY(Platform::writeLaunchAgent(file, program, QStringLiteral("Profile one"), true));
    QVERIFY(Platform::writeLaunchAgent(file, program, QStringLiteral("Profile one"), false));

    QSettings agent(file, QSettings::NativeFormat);
    QCOMPARE(agent.value(QStringLiteral("RunAtLoad")).toBool(), false);
    QCOMPARE(agent.value(QStringLiteral("ProgramArguments")).toStringList().size(), 3);
}

void TestAutorunOsx::anOldAgentOfOursNamesTheProfileOnce()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString file = dir.filePath(QStringLiteral("agent.plist"));
    writeOldAgent(file, label, program, true);

    QVERIFY(Platform::migrateLaunchAgent(file, program, QStringLiteral("Profile one")));
    QCOMPARE(argumentsOf(file), QStringList({program, QStringLiteral("-p"), QStringLiteral("Profile one")}));
    {
        const QSettings agent(file, QSettings::NativeFormat);
        QCOMPARE(agent.value(QStringLiteral("RunAtLoad")).toBool(), true);
        QCOMPARE(agent.value(QStringLiteral("Label")).toString(), label);
    }
    // Once: the agent names a profile now, so the next start, even of another profile, leaves it.
    QVERIFY(!Platform::migrateLaunchAgent(file, program, QStringLiteral("Profile two")));
    QCOMPARE(argumentsOf(file), QStringList({program, QStringLiteral("-p"), QStringLiteral("Profile one")}));
}

void TestAutorunOsx::anyOtherAgentIsLeftAsItIs()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString profile = QStringLiteral("Profile one");

    // No agent: nothing is written.
    const QString none = dir.filePath(QStringLiteral("none.plist"));
    QVERIFY(!Platform::migrateLaunchAgent(none, program, profile));
    QVERIFY(!QFile::exists(none));

    // The start with the Mac is off.
    const QString off = dir.filePath(QStringLiteral("off.plist"));
    writeOldAgent(off, label, program, false);
    QVERIFY(!Platform::migrateLaunchAgent(off, program, profile));
    QVERIFY(argumentsOf(off).isEmpty());

    // Another copy of the app, a build run from elsewhere for one, does not take over the agent.
    const QString elsewhere = dir.filePath(QStringLiteral("elsewhere.plist"));
    writeOldAgent(elsewhere, label, QStringLiteral("/Applications/Other.app/Contents/MacOS/khandaq"), true);
    QVERIFY(!Platform::migrateLaunchAgent(elsewhere, program, profile));
    QVERIFY(argumentsOf(elsewhere).isEmpty());

    // Not our agent.
    const QString foreign = dir.filePath(QStringLiteral("foreign.plist"));
    writeOldAgent(foreign, QStringLiteral("org.example.other"), program, true);
    QVERIFY(!Platform::migrateLaunchAgent(foreign, program, profile));
    QVERIFY(argumentsOf(foreign).isEmpty());

    // No profile open.
    const QString noProfile = dir.filePath(QStringLiteral("noprofile.plist"));
    writeOldAgent(noProfile, label, program, true);
    QVERIFY(!Platform::migrateLaunchAgent(noProfile, program, QString()));
    QVERIFY(argumentsOf(noProfile).isEmpty());
}

QTEST_GUILESS_MAIN(TestAutorunOsx)
#include "autorunosx_test.moc"
