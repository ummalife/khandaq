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

// KHANDAQ (links, task 11): a link a second instance was started with reaches the instance that
// runs, whole, over IPC, as AppManager::run posts it and Nexus takes it (docs/LINKS.md §13): the
// router of the running instance keeps it while the start window is up, instead of the event being
// dropped after IPC::EVENT_GC_TIMEOUT. The second instance is this test run again with --post.

#include "src/ipc.h"
#include "src/model/links/linkrouter.h"
#include "src/model/links/links.h"

#include <QCoreApplication>
#include <QProcess>
#include <QSignalSpy>
#include <QTemporaryDir>
#include <QtTest/QtTest>

namespace {
const char postFlag[] = "--post";
const QString eventKey = QStringLiteral("uri");
const QString isaId = QStringLiteral(
    "112C80E4A4C4B233B013958343C1D6068127EF7D1ED4D1B5AA60E6A3035293080BADF00DB16A");

/** The second instance: posts text as AppManager::run does and says whether it was taken. */
int postAndWait(const QString& text)
{
    IPC ipc(0);
    if (!ipc.isAttached()) {
        return 2;
    }
    const time_t event =
        ipc.postEvent(eventKey, Links::eventDataOf(text, IPC::EVENT_DATA_SIZE), 0);
    if (event == 0) {
        return 4;
    }
    return ipc.waitUntilAccepted(event, 15) ? 0 : 3;
}
} // namespace

class TestLinkIpc : public QObject
{
    Q_OBJECT
private slots:
    void aLinkFromASecondInstanceWaitsForSignIn();
    void anEventCarriesALinkWhole();

private:
    int runSecondInstance(const QString& text);
};

int TestLinkIpc::runSecondInstance(const QString& text)
{
    QProcess second;
    second.setProgram(QCoreApplication::applicationFilePath());
    second.setArguments({QLatin1String(postFlag), text});
    second.setProcessChannelMode(QProcess::ForwardedChannels);
    QSignalSpy finished(&second, SIGNAL(finished(int, QProcess::ExitStatus)));
    second.start();
    if (!second.waitForStarted(30000)) {
        return -1;
    }
    // The event loop of this instance runs meanwhile: its IPC looks at the events each second.
    if (!finished.wait(60000)) {
        second.kill();
        second.waitForFinished(5000);
        return -2;
    }
    return second.exitStatus() == QProcess::NormalExit ? second.exitCode() : -3;
}

void TestLinkIpc::aLinkFromASecondInstanceWaitsForSignIn()
{
    QTemporaryDir dir;
    QVERIFY(dir.isValid());
    IPC ipc(0);
    QVERIFY(ipc.isAttached());
    QVERIFY(ipc.isCurrentOwner());
    Links::PendingLinkStore store(dir.filePath(QStringLiteral("pending-link.json")));
    bool ready = false;
    Links::Router router(store, [&ready] { return ready; }, [] { return qint64(1764547200); });
    QStringList shown;
    router.setHandler(QStringLiteral("u"),
                      [&shown](const Links::Link& link) { shown << link.canonical; });
    // As Nexus registers it, from its start: the start window is up, the main window is not.
    ipc.registerEventHandler(eventKey, &Links::Router::takeEvent, &router);

    // A link with a name: longer than the 128 bytes an event carried before.
    const QString link =
        Links::buildLink(QStringLiteral("u"), isaId, QStringLiteral("Иса Дагестани Абдуллаев"));
    QVERIFY(link.toUtf8().size() > 128);
    QCOMPARE(runSecondInstance(link), 0);
    QVERIFY(shown.isEmpty());
    QVERIFY(!store.isEmpty());

    // Signed in: the card, once.
    ready = true;
    QVERIFY(router.deliverPending());
    QCOMPARE(shown, QStringList{link});
    QVERIFY(store.isEmpty());

    // With the main window up, one goes to the card at once.
    QCOMPARE(runSecondInstance(QStringLiteral("khandaq://u/") + link.mid(22)), 0);
    QCOMPARE(shown, (QStringList{link, link}));
    ipc.unregisterEventHandler(eventKey);
}

void TestLinkIpc::anEventCarriesALinkWhole()
{
    IPC ipc(0);
    QVERIFY(ipc.isAttached());
    // One byte stays for the NUL the data is read up to.
    QCOMPARE(ipc.postEvent(QStringLiteral("x"), QByteArray(IPC::EVENT_DATA_SIZE, 'a')), time_t(0));
    QVERIFY(ipc.postEvent(QStringLiteral("x"), QByteArray(IPC::EVENT_DATA_SIZE - 1, 'a'))
            != time_t(0));
    QVERIFY(IPC::EVENT_DATA_SIZE > Links::maxInputChars + 1);
}

int main(int argc, char* argv[])
{
    // The IPC of this test only, never the one of a Khandaq running on this computer: the key of
    // the shared memory is made of the user's name.
    const QByteArray user = "khandaq-link-ipc-test";
    if (argc < 2 || qstrcmp(argv[1], postFlag) != 0) {
        qputenv("USER", user + '-' + QByteArray::number(QCoreApplication::applicationPid()));
        qputenv("USERNAME", qgetenv("USER"));
    }
    QCoreApplication app(argc, argv);
    if (argc >= 3 && qstrcmp(argv[1], postFlag) == 0) {
        if (!qgetenv("USER").startsWith(user) && !qgetenv("USERNAME").startsWith(user)) {
            return 5;
        }
        return postAndWait(QString::fromUtf8(argv[2]));
    }
    TestLinkIpc test;
    return QTest::qExec(&test, argc, argv);
}

#include "linkipc_test.moc"
