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

// KHANDAQ (parity SYS-01): files a second start was given (Send to, Open with) reach the instance
// that runs, over IPC, as AppManager::run hands them over (Air::Share::handOver) and Nexus takes
// them (Air::Share::Inbox::takeEvent): every file, in their order, as one share, also when they
// need several events; they wait while no profile is open. The second start is this test run
// again with --share and the files.

#include "src/ipc.h"
#include "src/model/air/airshare.h"

#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QProcess>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

namespace {
const char shareFlag[] = "--share";

/** The second start: hands its files over as AppManager::run does, 0 when they were taken. */
int handOver(const QStringList& files)
{
    IPC ipc(0);
    if (!ipc.isAttached()) {
        return 2;
    }
    if (ipc.isCurrentOwner()) {
        return 4;
    }
    return Air::Share::handOver(ipc, files, 0, 15) ? 0 : 3;
}

bool write(const QString& path)
{
    QFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write("x") == 1;
}
} // namespace

class TestShareIpc : public QObject
{
    Q_OBJECT
private slots:
    void filesOfASecondStartReachTheInstanceThatRuns();

private:
    int runSecondStart(const QStringList& files);
};

int TestShareIpc::runSecondStart(const QStringList& files)
{
    QProcess second;
    second.setProgram(QCoreApplication::applicationFilePath());
    second.setArguments(QStringList{QLatin1String(shareFlag)} + files);
    second.setProcessChannelMode(QProcess::ForwardedChannels);
    QSignalSpy finished(&second, SIGNAL(finished(int, QProcess::ExitStatus)));
    second.start();
    if (!second.waitForStarted(30000)) {
        return -1;
    }
    // The event loop of this instance runs meanwhile: its IPC looks at the events each second.
    if (!finished.wait(90000)) {
        second.kill();
        second.waitForFinished(5000);
        return -2;
    }
    return second.exitStatus() == QProcess::NormalExit ? second.exitCode() : -3;
}

void TestShareIpc::filesOfASecondStartReachTheInstanceThatRuns()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    IPC ipc(0);
    QVERIFY(ipc.isAttached());
    QVERIFY(ipc.isCurrentOwner());
    Air::Share::Inbox inbox;
    bool ready = false;
    QVector<QStringList> taken;
    inbox.setReady([&ready] { return ready; });
    inbox.setTaker([&taken](const QStringList& files) { taken.append(files); });
    // As Nexus registers it, from its start: the start window is up, no profile is open.
    ipc.registerEventHandler(Air::Share::eventKey, &Air::Share::Inbox::takeEvent, &inbox);

    // Enough files with long names that they need several events, each name within the 255 bytes
    // Linux takes (the letters are 2 bytes in UTF-8: 120 of them made the names of the files 10 to
    // 29 256 bytes long, refused on Linux).
    QStringList files;
    for (int i = 0; i < 30; ++i) {
        const QString path = QDir::cleanPath(dir.filePath(QStringLiteral("Фото %1 ").arg(i)
                                                          + QString(110, QChar(0x0645))
                                                          + QStringLiteral(".jpg")));
        QVERIFY(write(path));
        files.append(path);
    }
    QVERIFY(Air::Share::eventDataOf(files, IPC::EVENT_DATA_SIZE).size() > 1);
    QCOMPARE(runSecondStart(files), 0);
    // Taken, and waiting: no profile is open yet.
    QTest::qWait(Air::Share::Inbox::settleMs * 2);
    QVERIFY(taken.isEmpty());
    QCOMPARE(inbox.waiting(), files);

    // The profile opens: one share, every file, in their order.
    ready = true;
    QTRY_VERIFY_WITH_TIMEOUT((inbox.deliver(), !taken.isEmpty()), Air::Share::Inbox::partSettleMs * 2);
    QCOMPARE(taken.size(), 1);
    QCOMPARE(taken.first(), files);

    // With the profile open, two files go at once as the next share.
    QCOMPARE(runSecondStart({files.at(3), files.at(1)}), 0);
    QTRY_COMPARE_WITH_TIMEOUT(taken.size(), 2, Air::Share::Inbox::settleMs * 6);
    QCOMPARE(taken.last(), (QStringList{files.at(3), files.at(1)}));
    ipc.unregisterEventHandler(Air::Share::eventKey);
}

int main(int argc, char* argv[])
{
    // The IPC of this test only, never the one of a Khandaq running on this computer: the key of
    // the shared memory is made of the user's name.
    const QByteArray user = "khandaq-share-ipc-test";
    if (argc < 2 || qstrcmp(argv[1], shareFlag) != 0) {
        qputenv("USER", user + '-' + QByteArray::number(QCoreApplication::applicationPid()));
        qputenv("USERNAME", qgetenv("USER"));
    }
    QCoreApplication app(argc, argv);
    if (argc >= 3 && qstrcmp(argv[1], shareFlag) == 0) {
        if (!qgetenv("USER").startsWith(user) && !qgetenv("USERNAME").startsWith(user)) {
            return 5;
        }
        return handOver(app.arguments().mid(2));
    }
    TestShareIpc test;
    return QTest::qExec(&test, argc, argv);
}

#include "shareipc_test.moc"
