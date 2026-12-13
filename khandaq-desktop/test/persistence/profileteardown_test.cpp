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

#include "src/core/core.h"
#include "src/core/coreav.h"
#include "src/persistence/history.h"
#include "src/persistence/paths.h"
#include "src/persistence/profile.h"
#include "src/persistence/settings.h"
#include "src/video/camerasource.h"
#include "src/widget/tool/imessageboxmanager.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QSemaphore>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QThread>
#include <QtTest/QtTest>

#include <memory>

namespace {
class QuietMessages : public IMessageBoxManager
{
public:
    void showInfo(const QString&, const QString&) override {}
    void showWarning(const QString&, const QString&) override {}
    void showError(const QString&, const QString&) override {}
    bool askQuestion(const QString&, const QString&, bool defaultAns, bool, bool) override
    {
        return defaultAns;
    }
    bool askQuestion(const QString&, const QString&, const QString&, const QString&,
                     bool defaultAns, bool) override
    {
        return defaultAns;
    }
    void confirmExecutableOpen(const QFileInfo&) override {}
};

// One node on this computer, at the discard port, as the core tests have it: the core asks nothing of the network.
const QByteArray localNodes = QByteArrayLiteral(
    "{\"nodes\":[{\"ipv4\":\"127.0.0.1\",\"ipv6\":\"-\",\"port\":9,\"tcp_ports\":[9],"
    "\"public_key\":\"0000000000000000000000000000000000000000000000000000000000000001\","
    "\"maintainer\":\"test\",\"status_udp\":true,\"status_tcp\":true}]}");
} // namespace

/**
 * KHANDAQ (task 18 S2, 09.12.2026): an open profile closes (Lock in the second space, Log out, Quit) with its core's
 * loop ended before the members it reads and calls go. The members of a Profile go in the reverse of their order:
 * the node list and the CoreAV before the core, whose destructor ended the loop only then. Offline, the loop reads the
 * node list every five seconds (Core::lookAtSystemNetwork) and at each pass; one read that came after the list went
 * called a pure virtual method on what was left of it, and the app aborted (once in about 60 closes of the second
 * space on Linux). The profile is made in the home folder of the test, which goes with it.
 */
class TestProfileTeardown : public QObject
{
    Q_OBJECT
public:
    explicit TestProfileTeardown(const QString& home_)
        : home{home_}
    {
    }

private slots:
    void initTestCase();
    void theLoopEndsBeforeWhatItReadsGoes();
    void theLoopOfARemovedProfileEndsToo();
    void stopWaitsForTheTurnUnderWay();

private:
    Profile* startedProfile(const QString& name);

    const QString home;
    QuietMessages messages;
    std::unique_ptr<Settings> settings;
    std::unique_ptr<CameraSource> camera;
};

void TestProfileTeardown::initTestCase()
{
    // A profile is made where the settings of the Khandaq of this computer are: the test runs only when that folder
    // lies in the home of the test, so that no real profile is ever touched.
    const QString folder = QDir::cleanPath(Paths().getSettingsDirPath());
    if (home.isEmpty() || !folder.startsWith(home + QLatin1Char('/'))) {
        // KHANDAQ (13.12.2026): on Windows the settings are in the AppData of the user who runs the test (Paths: its
        // home location), which no home of a test can hold: skipped there, with its reason, rather than failed.
#ifdef Q_OS_WIN
        QSKIP("On Windows the settings are in the user's own AppData, which a home of the test cannot hold");
#endif
        QFAIL(qPrintable(QStringLiteral("The settings would not stay in the test's home: ") + folder));
    }
    QVERIFY(QDir().mkpath(folder));
    settings.reset(new Settings(messages));
    camera.reset(new CameraSource(*settings));
    // The node list the profile's core reads is this computer's own (Paths::getUserNodesFilePath), over TCP alone.
    QFile nodes(settings->getPaths().getUserNodesFilePath());
    QVERIFY(nodes.open(QIODevice::WriteOnly));
    QCOMPARE(nodes.write(localNodes), static_cast<qint64>(localNodes.size()));
    nodes.close();
    settings->setEnableLanDiscovery(false);
    settings->setForceTCP(true);
}

Profile* TestProfileTeardown::startedProfile(const QString& name)
{
    Profile* const profile = Profile::createProfile(name, QString(), *settings, nullptr, *camera, messages);
    if (!profile) {
        return nullptr;
    }
    profile->startCore();
    QThread* const loop = profile->getCore().thread();
    if (!QTest::qWaitFor([loop] { return loop->isRunning(); }, 10000)) {
        delete profile;
        return nullptr;
    }
    return profile;
}

void TestProfileTeardown::theLoopEndsBeforeWhatItReadsGoes()
{
    Profile* const profile = startedProfile(QStringLiteral("teardown"));
    QVERIFY(profile);
    Core& core = profile->getCore();
    QThread* const loop = core.thread();
    History* const history = profile->getHistory();
    CoreAV* const av = core.getAv();
    QVERIFY(history);
    QVERIFY(av);
    // The history goes right after the node list; the CoreAV right before the core.
    bool loopRanAsHistoryWent = false;
    bool loopRanAsAvWent = false;
    QObject::connect(history, &QObject::destroyed, [&core, loop, &loopRanAsHistoryWent] {
        loopRanAsHistoryWent = loop->isRunning();
        if (loopRanAsHistoryWent) {
            // The read the loop makes offline, made now on its thread: the node list is gone by now if the loop
            // still runs, and the read aborts the test as it aborted the app.
            QMetaObject::invokeMethod(&core, "reconnect", Qt::BlockingQueuedConnection);
        }
    });
    QObject::connect(av, &QObject::destroyed, [loop, &loopRanAsAvWent] { loopRanAsAvWent = loop->isRunning(); });
    delete profile;
    QVERIFY(!loopRanAsHistoryWent);
    QVERIFY(!loopRanAsAvWent);
}

void TestProfileTeardown::theLoopOfARemovedProfileEndsToo()
{
    // Remove in You (Nexus::removeProfile): the profile goes with its core running until then.
    Profile* const profile = startedProfile(QStringLiteral("teardown-removed"));
    QVERIFY(profile);
    QThread* const loop = profile->getCore().thread();
    CoreAV* const av = profile->getCore().getAv();
    QVERIFY(av);
    bool loopRanAsAvWent = false;
    QObject::connect(av, &QObject::destroyed, [loop, &loopRanAsAvWent] { loopRanAsAvWent = loop->isRunning(); });
    profile->remove();
    delete profile;
    QVERIFY(!loopRanAsAvWent);
}

void TestProfileTeardown::stopWaitsForTheTurnUnderWay()
{
    // Core::stop() returns once the thread ended, not once the loop was only asked to end: a turn under way, here a
    // long one, is waited for, and nothing of it runs while the members go.
    Profile* const profile = startedProfile(QStringLiteral("teardown-stop"));
    QVERIFY(profile);
    Core& core = profile->getCore();
    QThread* const loop = core.thread();
    QSemaphore inTurn;
    QVERIFY(QMetaObject::invokeMethod(
        &core,
        [&inTurn] {
            inTurn.release();
            QThread::msleep(300);
        },
        Qt::QueuedConnection));
    inTurn.acquire();
    core.stop();
    const bool runningAfterStop = loop->isRunning();
    // A stop that did not wait would leave the profile's close waiting on a loop told to end: the turn ends first.
    loop->wait();
    delete profile;
    QVERIFY(!runningAfterStop);
}

int main(int argc, char* argv[])
{
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    // The profile and its settings go to a home of the test's own (CFFIXED_USER_HOME for the folders macOS gives).
    QTemporaryDir home;
    if (home.isValid()) {
        qputenv("HOME", QFile::encodeName(home.path()));
        qputenv("CFFIXED_USER_HOME", QFile::encodeName(home.path()));
        QStandardPaths::setTestModeEnabled(true);
    }
    QApplication app(argc, argv);
    TestProfileTeardown test(home.isValid() ? QDir::cleanPath(home.path()) : QString());
    return QTest::qExec(&test, argc, argv);
}

#include "profileteardown_test.moc"
