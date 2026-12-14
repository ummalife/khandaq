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

// KHANDAQ (parity SYS-01): Khandaq in the Send to menu of Windows, in a folder of the test's own,
// never the menu of the computer it runs on: the shortcut written, read back to this program, and
// taken away with nothing else of the folder; elsewhere there is no such menu.

#include "src/platform/sendto.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QFileInfo>
#include <QTemporaryDir>
#include <QtTest/QtTest>

class TestSendTo : public QObject
{
    Q_OBJECT
private slots:
    void theShortcutStartsThisProgram();
    void elsewhereThereIsNoMenu();
};

void TestSendTo::theShortcutStartsThisProgram()
{
    if (!SendTo::isSupported()) {
        QSKIP("Send to is a menu of Windows");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    const QString menu = dir.filePath(QStringLiteral("SendTo"));
    const QString program = QCoreApplication::applicationFilePath();
    // Another item of the menu, which stays.
    QVERIFY(QDir().mkpath(menu));
    QFile other(QDir(menu).filePath(QStringLiteral("Mail recipient.MAPIMail")));
    QVERIFY(other.open(QIODevice::WriteOnly));
    other.close();

    QVERIFY(!SendTo::isOn(menu, program));
    QVERIFY(SendTo::setOn(menu, program, true));
    QCOMPARE(SendTo::shortcutPath(menu), QDir(menu).filePath(QStringLiteral("Khandaq.lnk")));
    QVERIFY(QFileInfo::exists(SendTo::shortcutPath(menu)));
    QVERIFY(SendTo::isOn(menu, program));
    // The same program by another spelling of its path.
    QVERIFY(SendTo::isOn(menu, QDir::toNativeSeparators(program).toUpper()));
    // Another copy of Khandaq is not this one; putting this one there replaces it.
    QVERIFY(!SendTo::isOn(menu, dir.filePath(QStringLiteral("Other/khandaq.exe"))));
    QVERIFY(SendTo::setOn(menu, program, true));
    QVERIFY(SendTo::isOn(menu, program));

    QVERIFY(SendTo::setOn(menu, program, false));
    QVERIFY(!QFileInfo::exists(SendTo::shortcutPath(menu)));
    QVERIFY(!SendTo::isOn(menu, program));
    QVERIFY(other.exists());
    // Taking away what is not there is done already.
    QVERIFY(SendTo::setOn(menu, program, false));
}

void TestSendTo::elsewhereThereIsNoMenu()
{
    if (SendTo::isSupported()) {
        QSKIP("Windows has the menu");
    }
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    QVERIFY(!SendTo::setOn(dir.path(), QCoreApplication::applicationFilePath(), true));
    QVERIFY(!SendTo::isOn(dir.path(), QCoreApplication::applicationFilePath()));
    QVERIFY(QDir(dir.path()).entryList(QDir::NoDotAndDotDot | QDir::AllEntries).isEmpty());
    if (qEnvironmentVariableIsEmpty("KHANDAQ_SHOT_SENDTO")) {
        QVERIFY(SendTo::folder().isEmpty());
    }
}

QTEST_GUILESS_MAIN(TestSendTo)
#include "sendto_test.moc"
