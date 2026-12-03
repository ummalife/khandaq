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

#include "src/net/updatecheck.h"
#include "src/net/updateinstaller.h"
#include "src/widget/air/airoverlay.h"
#include "src/widget/air/airupdateflow.h"
#include "src/widget/air/airwidgets.h"
#include "test/net/updatetestkit.h"

#include <QApplication>
#include <QDir>
#include <QFile>
#include <QLabel>
#include <QLocale>
#include <QTcpServer>
#include <QTcpSocket>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

namespace {
/** The window of a new version up in window, if any. */
AirDialog* updateWindowOf(QWidget& window)
{
    for (AirDialog* const dialog : window.findChildren<AirDialog*>(QStringLiteral("airUpdateWindow"))) {
        if (dialog->isVisible()) {
            return dialog;
        }
    }
    return nullptr;
}

QString textOf(QWidget* dialog, const char* name)
{
    QLabel* const label = dialog->findChild<QLabel*>(QLatin1String(name));
    return label && label->isVisibleTo(dialog) ? label->text() : QString();
}

AirButton* buttonOf(QWidget* dialog, const char* name)
{
    return dialog->findChild<AirButton*>(QLatin1String(name));
}
} // namespace

/**
 * KHANDAQ (task 15): the window of a new version (docs/UPDATES.md sections 7 and 8) over a window of
 * its own, with a manifest kept from an earlier check, signed with a key made for the run: when it
 * shows and when it does not (a call, a voice recording, a file transfer; another dialog; Later), what
 * it says, and the required one that cannot be put aside but makes way for a call.
 */
class TestAirUpdateFlow : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void init();
    void cleanup();

    void showsTheVersionWhenTheWindowIsInFront();
    void laterPutsTheVersionOff();
    void waitsForTheCallToEnd();
    void neverCoversAnotherDialog();
    void showsOnceARun();
    void opensForCheckNowOutsideTheRollout();
    void holdsTheRequiredWindow();
    void requiredMakesWayForACall();
    void quitsOnlyWhenNothingIsBusy();

private:
    /** A check that has read release from its kept file, as after a start. */
    void keep(const UpdateTestRelease& release);
    void make(const char* running = "v0.2.64");

    std::unique_ptr<UpdateTestSigner> signer;
    /** The site of the downloads: it answers 404 to every request, at once. */
    QTcpServer site;
    std::unique_ptr<QTemporaryDir> temp;
    FakeUpdateSettings settings;
    std::unique_ptr<QWidget> window;
    std::unique_ptr<UpdateCheck> check;
    std::unique_ptr<UpdateInstaller> installer;
    AirUpdateFlow* flow = nullptr;
    bool busy = false;
};

void TestAirUpdateFlow::initTestCase()
{
    QVERIFY(sodium_init() >= 0);
    signer.reset(new UpdateTestSigner);
    // The interface in English, whatever the language of the computer that runs the test.
    QLocale::setDefault(QLocale(QLocale::English, QLocale::UnitedStates));
    QVERIFY(site.listen(QHostAddress::LocalHost));
    connect(&site, &QTcpServer::newConnection, this, [this] {
        while (QTcpSocket* const socket = site.nextPendingConnection()) {
            connect(socket, &QTcpSocket::disconnected, socket, &QObject::deleteLater);
            connect(socket, &QTcpSocket::readyRead, socket, [socket] {
                socket->readAll();
                socket->write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                socket->disconnectFromHost();
            });
        }
    });
}

void TestAirUpdateFlow::init()
{
    settings = FakeUpdateSettings{};
    busy = false;
    temp.reset(new QTemporaryDir);
    QVERIFY(temp->isValid());
    window.reset(new QWidget);
    window->resize(1000, 760);
    window->show();
    window->activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
}

void TestAirUpdateFlow::cleanup()
{
    flow = nullptr;
    window.reset();
    installer.reset();
    check.reset();
    temp.reset();
}

void TestAirUpdateFlow::keep(const UpdateTestRelease& release)
{
    const QString folder = temp->filePath(QStringLiteral("cache"));
    QVERIFY(QDir().mkpath(folder));
    const QByteArray text = release.text();
    QFile manifest(QDir(folder).filePath(QStringLiteral("khandaq-update.json")));
    QVERIFY(manifest.open(QIODevice::WriteOnly));
    manifest.write(text);
    QFile signature(QDir(folder).filePath(QStringLiteral("khandaq-update.json.sig")));
    QVERIFY(signature.open(QIODevice::WriteOnly));
    signature.write(signer->sign(text));
    // Fetched a moment ago.
    settings.state.insert(QStringLiteral("serial"), QString::number(release.serial));
    settings.state.insert(QStringLiteral("fetchedAt"),
                          QString::number(QDateTime::currentSecsSinceEpoch() - 60));
}

void TestAirUpdateFlow::make(const char* running)
{
    // Another run: what the last one made goes first.
    delete flow;
    flow = nullptr;
    installer.reset();
    UpdateCheck::Setup made;
    made.manifest =
        QUrl(QStringLiteral("http://127.0.0.1:%1/downloads/khandaq-update.json").arg(site.serverPort()));
    made.layout.kind = UpdatePlatform::Kind::LinuxPortable;
    made.layout.root = temp->filePath(QStringLiteral("Khandaq"));
    made.running = UpdateManifest::running(QString::fromLatin1(running), QString::fromLatin1(running));
    made.keys = {signer->key()};
    made.cacheDir = temp->filePath(QStringLiteral("cache"));
    check.reset(new UpdateCheck(settings, made));
    UpdateInstaller::Setup installing;
    installing.manifest = made.manifest;
    installing.layout = made.layout;
    UpdateManifest::parseVersion(QString::fromLatin1(running).mid(1), installing.running);
    installing.downloads = temp->filePath(QStringLiteral("downloads"));
    installing.busy = [this] { return busy; };
    installer.reset(new UpdateInstaller(settings, installing));
    flow = new AirUpdateFlow(*check, *installer, [this] { return busy; }, window.get());
}

void TestAirUpdateFlow::showsTheVersionWhenTheWindowIsInFront()
{
    keep(UpdateTestRelease{});
    make();
    QVERIFY(check->entry());
    QVERIFY(!updateWindowOf(*window));
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
    AirDialog* const shown = updateWindowOf(*window);
    QVERIFY(flow->windowOpen());
    QCOMPARE(textOf(shown, "updateVersions"), QStringLiteral("Your version: 0.2.64\nNew version: 0.2.65"));
    QCOMPARE(textOf(shown, "updateNotesTitle"), QStringLiteral("What's new"));
    // The notes in the language of the interface, here English, with their lines.
    QCOMPARE(textOf(shown, "updateNotesText"), QStringLiteral("Faster calls.\nFixes."));
    QVERIFY(textOf(shown, "updateReason").isEmpty());
    QVERIFY(textOf(shown, "updateBusy").isEmpty());
    QVERIFY(buttonOf(shown, "updateMore")->isVisibleTo(shown));
    QCOMPARE(buttonOf(shown, "updateMore")->text(), QStringLiteral("More on khandaq.org"));
    QCOMPARE(buttonOf(shown, "dialogCancel")->text(), QStringLiteral("Later"));
    QVERIFY(buttonOf(shown, "dialogCancel")->isVisibleTo(shown));
    QCOMPARE(buttonOf(shown, "dialogConfirm")->text(), QStringLiteral("Update"));
    QVERIFY(buttonOf(shown, "dialogConfirm")->isEnabled());
    // Under it, the band says so too.
    QVERIFY(flow->bandWanted());
}

void TestAirUpdateFlow::laterPutsTheVersionOff()
{
    keep(UpdateTestRelease{});
    make();
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
    QTest::mouseClick(buttonOf(updateWindowOf(*window), "dialogCancel"), Qt::LeftButton);
    QTRY_VERIFY_WITH_TIMEOUT(!updateWindowOf(*window), 2000);
    QVERIFY(settings.state.value(QStringLiteral("later.linux.portable")).startsWith(QStringLiteral("0.2.65 ")));
    QVERIFY(check->laterHolds());
    // And the band goes with it.
    QVERIFY(!flow->bandWanted());

    // Esc is Later as well, in another run.
    settings = FakeUpdateSettings{};
    keep(UpdateTestRelease{});
    make();
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
    QTest::keyClick(updateWindowOf(*window), Qt::Key_Escape);
    QTRY_VERIFY_WITH_TIMEOUT(!updateWindowOf(*window), 2000);
    QVERIFY(check->laterHolds());
}

void TestAirUpdateFlow::waitsForTheCallToEnd()
{
    keep(UpdateTestRelease{});
    make();
    busy = true;
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    // The band says a version is out meanwhile.
    QCOMPARE(flow->decision().why, QStringLiteral("busy"));
    QVERIFY(flow->bandWanted());
    // The call ends: the window comes by itself.
    busy = false;
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 5000);

    // A call that starts while it is up: Update is off, and a line says why.
    busy = true;
    QTRY_VERIFY_WITH_TIMEOUT(!buttonOf(updateWindowOf(*window), "dialogConfirm")->isEnabled(), 5000);
    QCOMPARE(textOf(updateWindowOf(*window), "updateBusy"),
             QStringLiteral("You can update when the call, the voice recording or the file transfer ends."));
    busy = false;
    QTRY_VERIFY_WITH_TIMEOUT(buttonOf(updateWindowOf(*window), "dialogConfirm")->isEnabled(), 5000);
    QVERIFY(textOf(updateWindowOf(*window), "updateBusy").isEmpty());
}

void TestAirUpdateFlow::neverCoversAnotherDialog()
{
    keep(UpdateTestRelease{});
    make();
    // Not while another window is in front: the activation of this one looks again
    // (Widget::changeEvent).
    auto* const front = new QWidget;
    front->setAttribute(Qt::WA_DeleteOnClose);
    front->show();
    front->activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(front));
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    front->close();
    window->activateWindow();
    QVERIFY(QTest::qWaitForWindowActive(window.get()));
    // Nor over another dialog of the app: it comes by itself once that one is answered.
    AirDialog* const other = AirDialog::confirm(window.get(), QStringLiteral("Delete the chat?"), QString(),
                                                QStringLiteral("Delete"), AirDialog::Verb::Danger, nullptr);
    QVERIFY(other);
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    QVERIFY(other->isVisible());
    other->cancel();
    // Answered is no longer open, before Qt deletes it.
    QVERIFY(!AirDialog::anyOpen());
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 5000);
}

void TestAirUpdateFlow::showsOnceARun()
{
    keep(UpdateTestRelease{});
    make();
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
    // Update closes it and starts the download; nothing is put off.
    QTest::mouseClick(buttonOf(updateWindowOf(*window), "dialogConfirm"), Qt::LeftButton);
    QTRY_VERIFY_WITH_TIMEOUT(!updateWindowOf(*window), 2000);
    QVERIFY(!check->laterHolds());
    QVERIFY(installer->stage() != UpdateInstaller::Stage::Idle);
    installer->cancel();
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    QCOMPARE(flow->decision().why, QStringLiteral("session"));
    QVERIFY(flow->bandWanted());
}

void TestAirUpdateFlow::opensForCheckNowOutsideTheRollout()
{
    UpdateTestRelease release;
    release.rollout = 0;
    keep(release);
    make();
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    QVERIFY(!flow->bandWanted());
    // Check now: what the check finds opens the window, whatever the rollout.
    flow->checkRequested();
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
}

void TestAirUpdateFlow::holdsTheRequiredWindow()
{
    UpdateTestRelease release;
    release.kind = QStringLiteral("important");
    release.minimum = QJsonObject{{QStringLiteral("version"), QStringLiteral("0.2.65")},
                                  {QStringLiteral("reason"), QStringLiteral("security")},
                                  {QStringLiteral("detail"),
                                   QJsonObject{{QStringLiteral("en"), QStringLiteral("Calls could leak.")}}}};
    keep(release);
    make();
    flow->evaluate();
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 2000);
    AirDialog* const shown = updateWindowOf(*window);
    QCOMPARE(textOf(shown, "updateReason"),
             QStringLiteral("This version has a serious security problem. Update to keep your conversations safe."));
    QCOMPARE(textOf(shown, "updateDetail"), QStringLiteral("Calls could leak."));
    // No Later; Esc and a click beside it do nothing.
    QVERIFY(!buttonOf(shown, "dialogCancel")->isVisibleTo(shown));
    QTest::keyClick(shown, Qt::Key_Escape);
    QTest::mouseClick(shown, Qt::LeftButton, Qt::NoModifier, QPoint(5, 5));
    QTest::qWait(300);
    QCOMPARE(updateWindowOf(*window), shown);
    QVERIFY(!check->laterHolds());
    // Update stays up and says how it goes; here the download fails (the site answers 404), and the app can
    // go on until the next start.
    QTest::mouseClick(buttonOf(shown, "dialogConfirm"), Qt::LeftButton);
    QTRY_COMPARE_WITH_TIMEOUT(installer->stage(), UpdateInstaller::Stage::Failed, 10000);
    QTRY_VERIFY_WITH_TIMEOUT(buttonOf(shown, "dialogChoice0"), 2000);
    QCOMPARE(updateWindowOf(*window), shown);
    QCOMPARE(textOf(shown, "updateStatus"), QStringLiteral("The download did not finish"));
    QCOMPARE(buttonOf(shown, "dialogChoice0")->text(), QStringLiteral("Continue for now"));
    QTest::mouseClick(buttonOf(shown, "dialogChoice0"), Qt::LeftButton);
    QTRY_VERIFY_WITH_TIMEOUT(!updateWindowOf(*window), 2000);
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    // The band still says so.
    QVERIFY(flow->bandWanted());
}

void TestAirUpdateFlow::requiredMakesWayForACall()
{
    UpdateTestRelease release;
    release.minimum = QJsonObject{{QStringLiteral("version"), QStringLiteral("0.2.65")},
                                  {QStringLiteral("reason"), QStringLiteral("compatibility")}};
    keep(release);
    make();
    // Not over a call that is under way.
    busy = true;
    flow->evaluate();
    QTest::qWait(300);
    QVERIFY(!updateWindowOf(*window));
    QCOMPARE(flow->decision().why, QStringLiteral("required-busy"));
    busy = false;
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 5000);
    // A call that comes while it is up: it goes, without Later, and comes back after.
    busy = true;
    QTRY_VERIFY_WITH_TIMEOUT(!updateWindowOf(*window), 5000);
    QVERIFY(!check->laterHolds());
    busy = false;
    QTRY_VERIFY_WITH_TIMEOUT(updateWindowOf(*window), 5000);
}

void TestAirUpdateFlow::quitsOnlyWhenNothingIsBusy()
{
    keep(UpdateTestRelease{});
    make();
    int quits = 0;
    flow->whenIdle([&quits] { ++quits; });
    QCOMPARE(quits, 1);
    busy = true;
    flow->whenIdle([&quits] { ++quits; });
    QTest::qWait(2500);
    QCOMPARE(quits, 1);
    busy = false;
    QTRY_COMPARE_WITH_TIMEOUT(quits, 2, 5000);
}

int main(int argc, char* argv[])
{
    // The widgets need a platform, not a screen: CI runs the tests without a display.
    if (qEnvironmentVariableIsEmpty("QT_QPA_PLATFORM")) {
        qputenv("QT_QPA_PLATFORM", "offscreen");
    }
    QApplication app(argc, argv);
    TestAirUpdateFlow test;
    return QTest::qExec(&test, argc, argv);
}

#include "airupdateflow_test.moc"
