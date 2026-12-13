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

#include "src/platform/apprestart.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QProcess>
#include <QTemporaryDir>
#include <QTimer>
#include <QtTest/QtTest>

#include <cstdio>
#include <tuple>

/**
 * KHANDAQ (13.12.2026, UPDATES.md 9.1): after the Linux package manager put a new version in place
 * of the running one, Restart starts what is at the program's path now, the new version, not the
 * file the running process was started from. The test runs a copy of itself as the running Khandaq,
 * puts a new program at that copy's path as dpkg does (a file written beside it and renamed over
 * it), and lets the copy restart.
 */
class TestAppRestart : public QObject
{
    Q_OBJECT

private slots:
    void startsWhatIsNowAtTheProgramsPath();
};

namespace {
const char childSwitch[] = "--restart-child";
const char restartedSwitch[] = "--restarted";

bool writeFile(const QString& path, const QByteArray& bytes)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size();
}

/** The running Khandaq: reads the path of its program at its start, as Khandaq does, waits for the
 * test to replace the program, then restarts. */
int runAsKhandaq(int argc, char* argv[])
{
    QCoreApplication app(argc, argv);
    const QDir folder(QString::fromLocal8Bit(argv[2]));
    std::ignore = QCoreApplication::applicationFilePath();
    writeFile(folder.filePath(QStringLiteral("ready")), "");
    QTimer poll;
    QObject::connect(&poll, &QTimer::timeout, &app, [&folder, &poll] {
        if (QFileInfo::exists(folder.filePath(QStringLiteral("go")))) {
            poll.stop();
            AppRestart::request({QString::fromLatin1(restartedSwitch),
                                 folder.filePath(QStringLiteral("record"))});
        }
    });
    poll.start(50);
    QTimer::singleShot(20000, &app, &QCoreApplication::quit);
    const int code = app.exec();
    AppRestart::startIfRequested();
    return code;
}
} // namespace

void TestAppRestart::startsWhatIsNowAtTheProgramsPath()
{
#if defined(Q_OS_UNIX)
    QTemporaryDir temp;
    QVERIFY(temp.isValid());
    const QString program = temp.filePath(QStringLiteral("khandaq.bin"));
    const QString record = temp.filePath(QStringLiteral("record"));
    QVERIFY(QFile::copy(QCoreApplication::applicationFilePath(), program));
    QVERIFY(QFile::setPermissions(program, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    QProcess khandaq;
    khandaq.start(program, {QString::fromLatin1(childSwitch), temp.path()});
    QVERIFY(khandaq.waitForStarted());
    QVERIFY(QTest::qWaitFor([&temp] { return QFileInfo::exists(temp.filePath(QStringLiteral("ready"))); },
                            20000));
    // As dpkg does: the new program is written beside the old one and renamed over it, while the
    // running process keeps the old file open.
    const QString fresh = program + QStringLiteral(".dpkg-new");
    QVERIFY(writeFile(fresh, "#!/bin/sh\nprintf '%s' \"new $*\" > \"$2\"\n"));
    QVERIFY(QFile::setPermissions(fresh, QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner));
    QCOMPARE(std::rename(QFile::encodeName(fresh).constData(), QFile::encodeName(program).constData()), 0);
    QVERIFY(writeFile(temp.filePath(QStringLiteral("go")), ""));
    QVERIFY(khandaq.waitForFinished(20000));
    QCOMPARE(khandaq.exitCode(), 0);
    QVERIFY(QTest::qWaitFor([&record] { return QFileInfo::exists(record) && QFileInfo(record).size() > 0; },
                            20000));
    QFile written(record);
    QVERIFY(written.open(QIODevice::ReadOnly));
    // The new program, with the arguments of the restart.
    QCOMPARE(written.readAll(), QByteArray("new ") + restartedSwitch + ' ' + record.toLocal8Bit());
#else
    QSKIP("The package manager's restart is a Linux one; the program is replaced as on Unix");
#endif
}

int main(int argc, char* argv[])
{
    if (argc >= 3 && qstrcmp(argv[1], childSwitch) == 0) {
        return runAsKhandaq(argc, argv);
    }
    if (argc >= 3 && qstrcmp(argv[1], restartedSwitch) == 0) {
        // The old program started again: the restart did not take the new one.
        QFile record(QString::fromLocal8Bit(argv[2]));
        return record.open(QIODevice::WriteOnly) && record.write("old") == 3 ? 0 : 1;
    }
    QCoreApplication app(argc, argv);
    TestAppRestart test;
    return QTest::qExec(&test, argc, argv);
}

#include "apprestart_test.moc"
