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

#include "src/net/sshsig.h"
#include "src/net/updatecheck.h"
#include "src/net/updateinstaller.h"
#include "src/persistence/iupdatesettings.h"
#include "test/net/updatetestkit.h"

#include <QCryptographicHash>
#include <QDateTime>
#include <QDir>
#include <QFile>
#include <QHash>
#include <QSignalSpy>
#include <QTcpServer>
#include <QTcpSocket>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

namespace {
struct Answer
{
    int status = 200;
    QByteArray body;
    QByteArray headers;
    /** The length the headers announce, when it is not the body's. */
    qint64 announced = -1;
    /** Nothing is ever answered. */
    bool silent = false;
    /** The connection stays open after the body. */
    bool hold = false;
};

Answer answer(int status, const QByteArray& body)
{
    Answer made;
    made.status = status;
    made.body = body;
    return made;
}

/** The bytes the manifest describes for every channel. */
QByteArray artifact()
{
    QByteArray bytes(3000, Qt::Uninitialized);
    for (int i = 0; i < bytes.size(); ++i) {
        bytes[i] = static_cast<char>((i * 7 + 3) % 256);
    }
    return bytes;
}

/** A program in the place of pkexec: it writes what it was given beside it and ends with the code
 * the test leaves there. */
constexpr char fakePkexec[] = "#!/bin/sh\n"
                              "here=$(dirname \"$0\")\n"
                              "printf '%s\\n' \"$@\" > \"$here/pkexec-args\"\n"
                              "exit $(cat \"$here/pkexec-code\")\n";
} // namespace

/** An HTTP server on 127.0.0.1 that answers each path as it is told and keeps every request. */
class LocalServer : public QObject
{
    Q_OBJECT
public:
    LocalServer()
    {
        server.listen(QHostAddress::LocalHost, 0);
        connect(&server, &QTcpServer::newConnection, this, &LocalServer::accept);
    }

    /**
     * A socket still open here (an answer held, as stopsWhenAsked holds one) goes with the server,
     * after pending: its disconnected must not reach accept's slot then, which removes it from
     * pending (a use after free AddressSanitizer saw, a crash on Linux).
     */
    ~LocalServer() override
    {
        for (QTcpSocket* const socket : server.findChildren<QTcpSocket*>()) {
            socket->disconnect(this);
        }
    }

    QUrl url(const QString& path) const
    {
        return QUrl(QStringLiteral("http://127.0.0.1:%1%2").arg(server.serverPort()).arg(path));
    }

    QHash<QString, Answer> answers;
    QList<QByteArray> requests;

private:
    void accept()
    {
        while (QTcpSocket* const socket = server.nextPendingConnection()) {
            connect(socket, &QTcpSocket::readyRead, this, [this, socket] { serve(socket); });
            connect(socket, &QTcpSocket::disconnected, this, [this, socket] {
                pending.remove(socket);
                socket->deleteLater();
            });
        }
    }

    void serve(QTcpSocket* socket)
    {
        QByteArray& buffer = pending[socket];
        buffer += socket->readAll();
        const int end = buffer.indexOf("\r\n\r\n");
        if (end < 0) {
            return;
        }
        const QByteArray request = buffer.left(end + 4);
        buffer.remove(0, end + 4);
        requests.append(request);
        const QList<QByteArray> words = request.split(' ');
        const QString path = words.size() > 1 ? QString::fromLatin1(words.at(1)) : QString();
        const Answer reply = answers.value(path, answer(404, "not here"));
        if (reply.silent) {
            return;
        }
        QByteArray response = "HTTP/1.1 " + QByteArray::number(reply.status) + " Answer\r\n";
        response += "Content-Length: "
                    + QByteArray::number(reply.announced >= 0 ? reply.announced : reply.body.size())
                    + "\r\n";
        response += reply.headers;
        response += "Connection: close\r\n\r\n";
        response += reply.body;
        socket->write(response);
        if (!reply.hold) {
            socket->disconnectFromHost();
        }
    }

    QTcpServer server;
    QHash<QTcpSocket*, QByteArray> pending;
};

/**
 * KHANDAQ (0.2.66): the update check and the download against a server on this machine, with the
 * manifest signed by a throwaway key: what is offered, what is refused before a byte of it is read
 * as JSON, what the requests say about who asks, and that a download is kept only when it is the
 * file the signed manifest describes.
 *
 * KHANDAQ (task 15): the manifest of every platform (khandaq-update.json), signed in the test with a
 * key made for the run: what is kept across starts, the one If-Modified-Since, the highest version
 * the older manifest showed, Later, and an update that waits for a call, a voice recording or a file
 * transfer, then for the package manager.
 */
class TestUpdateCheck : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void init();
    void cleanup();

    void offersTheVersionTheSignedManifestNames();
    void saysUpToDate();
    void sendsNothingThatTellsWhoAsks();
    void refusesATamperedManifest();
    void refusesASignatureOfAnotherNameSpace();
    void refusesTheOlderManifest();
    void refusesAManifestSignedByAnotherKey();
    void refusesRedirects();
    void refusesOversizedAnswers();
    void givesUpOnASilentServer();
    void neverGoesBelowTheHighestSeen();
    void keepsTheHighestVersionTheOlderManifestShowed();
    void refusesAManifestOlderThanOneSeen();
    void takesTheSameManifestAgain();
    void asksOnlyWhetherTheManifestChanged();
    void keepsTheVerifiedManifestAcrossStarts();
    void dropsAKeptManifestThatChanged();
    void checksOnlyReleaseBuilds();
    void sendsNothingWithoutAUsableProxy();
    void checksAgainOnlyAfterADay();
    void waitsLongerAfterAFailedCheck();
    void checksSoonAfterTheWindowComesForward();
    void laterHidesTheVersionForTheInterval();
    void requiresOnlyWhileTheManifestIsFresh();
    void leavesOutsideTheRolloutUntilAsked();

    void keepsTheVerifiedDownload();
    void reusesAVerifiedDownload();
    void deletesADownloadThatIsNotTheSignedFile();
    void stopsADownloadLargerThanTheManifestSays();
    void saysWhenTheDownloadFails();
    void stopsWhenAsked();
    void givesTheCommandForAPackage();
    void cleansUpEarlierDownloads();
    void cleanUpSparesADownloadUnderWay();
    void installsThePackageWithPkexec();
    void saysWhatPkexecAnswered();
    void waitsWhileBusy();
    void stopsAnUpdateThatWaits();

private:
    UpdateCheck::Setup setup(UpdatePlatform::Kind kind, const char* running) const;
    UpdateInstaller::Setup installSetup(UpdatePlatform::Kind kind, const char* running) const;
    /** Checks, and gives back the offer when there is one. */
    bool offered(UpdateCheck& check);
    void serve(const UpdateTestRelease& release);
    void serveSigned(const QByteArray& manifest, const QByteArray& signature);
    QString pkexecIn(const QString& folder, int code) const;
    static bool finished(UpdateInstaller& installer);

    std::unique_ptr<UpdateTestSigner> signer;
    UpdateTestRelease release;
    LocalServer* server = nullptr;
    QTemporaryDir* temp = nullptr;
    FakeUpdateSettings settings;
    /** The clock of the check, when a test turns it; 0 for the real one. */
    qint64 clockNow = 0;
};

namespace {
const QString manifestPath = QStringLiteral("/downloads/khandaq-update.json");
const QString portablePath = QStringLiteral("/downloads/khandaq-linux-x86_64-portable.tar.gz");
const QString debPath = QStringLiteral("/downloads/khandaq-messenger_amd64.deb");
const QString portableKey = QStringLiteral("linux-portable-x86_64");
const QString debKey = QStringLiteral("linux-deb-amd64");
const QString seenPortable = QStringLiteral("seen.linux.portable");
const QString seenDeb = QStringLiteral("seen.linux.deb");
} // namespace

void TestUpdateCheck::initTestCase()
{
    QVERIFY(sodium_init() >= 0);
    signer.reset(new UpdateTestSigner);
    QCOMPARE(QCryptographicHash::hash(artifact(), QCryptographicHash::Sha256).toHex(),
             release.sha256.toLatin1());
}

void TestUpdateCheck::init()
{
    settings = FakeUpdateSettings{};
    release = UpdateTestRelease{};
    clockNow = 0;
    server = new LocalServer;
    temp = new QTemporaryDir;
    QVERIFY(temp->isValid());
    serve(release);
    server->answers.insert(portablePath, answer(200, artifact()));
    server->answers.insert(debPath, answer(200, artifact()));
}

void TestUpdateCheck::cleanup()
{
    delete server;
    server = nullptr;
    delete temp;
    temp = nullptr;
}

void TestUpdateCheck::serve(const UpdateTestRelease& made)
{
    const QByteArray text = made.text();
    serveSigned(text, signer->sign(text));
}

void TestUpdateCheck::serveSigned(const QByteArray& body, const QByteArray& sig)
{
    server->answers.insert(manifestPath, answer(200, body));
    server->answers.insert(manifestPath + QStringLiteral(".sig"), answer(200, sig));
}

UpdateCheck::Setup TestUpdateCheck::setup(UpdatePlatform::Kind kind, const char* running) const
{
    UpdateCheck::Setup made;
    made.manifest = server->url(manifestPath);
    made.layout.kind = kind;
    made.layout.root = temp->filePath(QStringLiteral("Khandaq"));
    made.running = UpdateManifest::running(QString::fromLatin1(running), QString::fromLatin1(running));
    made.keys = {signer->key()};
    made.cacheDir = temp->filePath(QStringLiteral("cache"));
    made.timeoutMs = 2000;
    const qint64* const turned = &clockNow;
    made.clock = [turned] { return *turned ? *turned : QDateTime::currentSecsSinceEpoch(); };
    return made;
}

UpdateInstaller::Setup TestUpdateCheck::installSetup(UpdatePlatform::Kind kind, const char* running) const
{
    UpdateInstaller::Setup made;
    made.manifest = server->url(manifestPath);
    made.layout.kind = kind;
    made.layout.root = temp->filePath(QStringLiteral("Khandaq"));
    UpdateManifest::parseVersion(QString::fromLatin1(running), made.running);
    made.downloads = temp->filePath(QStringLiteral("My 'downloads'"));
    made.stallMs = 2000;
    return made;
}

QString TestUpdateCheck::pkexecIn(const QString& folder, int code) const
{
    QDir().mkpath(folder);
    const QString path = QDir(folder).filePath(QStringLiteral("pkexec"));
    QFile program(path);
    program.open(QIODevice::WriteOnly);
    program.write(fakePkexec);
    program.close();
    program.setPermissions(QFile::ReadOwner | QFile::WriteOwner | QFile::ExeOwner);
    QFile answer(QDir(folder).filePath(QStringLiteral("pkexec-code")));
    answer.open(QIODevice::WriteOnly);
    answer.write(QByteArray::number(code));
    return path;
}

bool TestUpdateCheck::offered(UpdateCheck& check)
{
    QSignalSpy available(&check, &UpdateCheck::updateAvailable);
    QSignalSpy current(&check, &UpdateCheck::upToDate);
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    check.checkForUpdate();
    QElapsedTimer clock;
    clock.start();
    while (available.count() + current.count() + failed.count() == 0 && clock.elapsed() < 10000) {
        QTest::qWait(10);
    }
    // One ending, and only one.
    QTest::qWait(50);
    return available.count() + current.count() + failed.count() == 1 && available.count() == 1
           && !check.checking();
}

bool TestUpdateCheck::finished(UpdateInstaller& installer)
{
    QElapsedTimer clock;
    clock.start();
    while (installer.stage() == UpdateInstaller::Stage::Downloading && clock.elapsed() < 10000) {
        QTest::qWait(20);
    }
    return installer.stage() != UpdateInstaller::Stage::Downloading;
}

void TestUpdateCheck::offersTheVersionTheSignedManifestNames()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(check.supported());
    QCOMPARE(check.platform(), QStringLiteral("linux"));
    QCOMPARE(check.channel(), QStringLiteral("portable"));
    QSignalSpy available(&check, &UpdateCheck::updateAvailable);
    QSignalSpy changed(&check, &UpdateCheck::changed);
    const qint64 before = QDateTime::currentSecsSinceEpoch();
    QVERIFY(offered(check));
    QCOMPARE(available.first().first().toString(), QStringLiteral("0.2.65"));
    QCOMPARE(changed.count(), 1);
    QVERIFY(check.hasOffer());
    QCOMPARE(check.offer().file, QStringLiteral("khandaq-linux-x86_64-portable.tar.gz"));
    QCOMPARE(check.offer().size, qint64{3000});
    QCOMPARE(check.offer().sha256.toHex(), release.sha256.toLatin1());
    QCOMPARE(UpdateManifest::toString(check.offer().version), QStringLiteral("0.2.65"));
    QCOMPARE(check.entry()->notesUrl, QStringLiteral("https://khandaq.org/changelog"));
    // Not asked for, in the first run: the window.
    QCOMPARE(UpdatePolicy::actionName(check.decide(false, false).action), QStringLiteral("prompt"));
    QCOMPARE(settings.state.value(seenPortable), QStringLiteral("0.2.65"));
    QCOMPARE(settings.state.value(QStringLiteral("serial")), QString::number(release.serial));
    QVERIFY(settings.state.value(QStringLiteral("fetchedAt")).toLongLong() >= before);
    QCOMPARE(QByteArray::fromHex(settings.state.value(QStringLiteral("seed")).toLatin1()).size(), 32);
    // The older manifest's own keeping is not touched.
    QCOMPARE(settings.manifestSerial, qint64{0});
    QVERIFY(settings.highestSeen.isEmpty());
    QVERIFY(settings.lastCheck >= before);
    QVERIFY(settings.saves >= 1);
    // The manifest, then its signature; both kept.
    QCOMPARE(server->requests.size(), 2);
    QVERIFY(QFileInfo::exists(temp->filePath(QStringLiteral("cache/khandaq-update.json"))));
    QVERIFY(QFileInfo::exists(temp->filePath(QStringLiteral("cache/khandaq-update.json.sig"))));
}

void TestUpdateCheck::saysUpToDate()
{
    // The Linux package is still 0.2.64.
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.64"));
    QSignalSpy current(&check, &UpdateCheck::upToDate);
    QVERIFY(!offered(check));
    QCOMPARE(current.count(), 1);
    QVERIFY(!check.hasOffer());
    QCOMPARE(check.decide(false, true).why, QStringLiteral("up-to-date"));
    QCOMPARE(settings.state.value(seenDeb), QStringLiteral("0.2.64"));
    QVERIFY(settings.lastCheck > 0);
}

void TestUpdateCheck::sendsNothingThatTellsWhoAsks()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(server->requests.size(), 3);
    const QByteArray seed = settings.state.value(QStringLiteral("seed")).toLatin1();
    for (const QByteArray& request : server->requests) {
        QVERIFY2(request.startsWith("GET /downloads/"), request.constData());
        const QByteArray lower = request.toLower();
        QVERIFY2(request.contains("\r\nUser-Agent: Khandaq\r\n"), request.constData());
        QVERIFY2(request.contains("\r\nAccept-Language: *\r\n"), request.constData());
        QVERIFY2(request.contains("\r\nAccept-Encoding: identity\r\n"), request.constData());
        QVERIFY2(!lower.contains("cookie"), request.constData());
        QVERIFY2(!lower.contains("0.2.64"), request.constData());
        QVERIFY2(!lower.contains("referer"), request.constData());
        QVERIFY2(!lower.contains("authorization"), request.constData());
        QVERIFY2(!lower.contains("if-none-match"), request.constData());
        // The rollout's random bytes never leave the computer.
        QVERIFY2(!lower.contains(seed.toLower()), request.constData());
        QVERIFY2(!lower.contains("?"), request.constData());
    }
    // Nothing to compare with yet: the first request asks for the file as it is.
    QVERIFY(!server->requests.first().toLower().contains("if-modified-since"));
}

void TestUpdateCheck::refusesATamperedManifest()
{
    QByteArray tampered = release.text();
    const QByteArray sig = signer->sign(tampered);
    tampered.replace("0.2.64", "0.2.99");
    serveSigned(tampered, sig);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    QVERIFY(!check.hasOffer());
    QVERIFY(!check.entry());
    // Nothing of what came is kept.
    QVERIFY(!settings.state.contains(seenDeb));
    QVERIFY(!settings.state.contains(QStringLiteral("serial")));
    QCOMPARE(settings.lastCheck, qint64{0});
    QVERIFY(!QFileInfo::exists(temp->filePath(QStringLiteral("cache/khandaq-update.json"))));
}

void TestUpdateCheck::refusesASignatureOfAnotherNameSpace()
{
    const QByteArray text = release.text();
    for (const QByteArray& other : {QByteArray("khandaq-desktop-update"), QByteArray("khandaq-release")}) {
        serveSigned(text, signer->sign(text, other));
        UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
        QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
        QVERIFY(!offered(check));
        QCOMPARE(failed.count(), 1);
    }
}

void TestUpdateCheck::refusesTheOlderManifest()
{
    // A manifest of the older schema, signed in its namespace, is not one this reads.
    const QByteArray older = QByteArrayLiteral(
        "{\"schema\":\"khandaq-desktop-update/1\",\"serial\":1764720000,\"version\":\"0.2.65\"}");
    serveSigned(older, signer->sign(older, "khandaq-desktop-update"));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    serveSigned(older, signer->sign(older));
    QVERIFY(!offered(check));
    QVERIFY(!check.entry());
}

void TestUpdateCheck::refusesAManifestSignedByAnotherKey()
{
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    // The release key, which never signed this.
    made.keys = UpdateEndpoint::trustedKeys().mid(0, 1);
    UpdateCheck check(settings, made);
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
}

void TestUpdateCheck::refusesRedirects()
{
    Answer moved = answer(302, QByteArray());
    moved.headers = "Location: " + server->url(QStringLiteral("/elsewhere.json")).toEncoded() + "\r\n";
    server->answers.insert(manifestPath, moved);
    server->answers.insert(QStringLiteral("/elsewhere.json"), answer(200, release.text()));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    QCOMPARE(server->requests.size(), 1);
}

void TestUpdateCheck::refusesOversizedAnswers()
{
    const QByteArray text = release.text();
    // Larger than the limit as it comes.
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.manifestLimit = text.size() - 1;
    {
        UpdateCheck check(settings, made);
        QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
        QVERIFY(!offered(check));
        QCOMPARE(failed.count(), 1);
    }
    // Announced as larger than the limit: never read.
    Answer huge = answer(200, text);
    huge.announced = 10 * 1024 * 1024;
    huge.hold = true;
    server->answers.insert(manifestPath, huge);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QElapsedTimer clock;
    clock.start();
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    // Refused at once rather than by the timeout.
    QVERIFY(clock.elapsed() < 1500);
}

void TestUpdateCheck::givesUpOnASilentServer()
{
    Answer silent;
    silent.silent = true;
    server->answers.insert(manifestPath, silent);
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.timeoutMs = 300;
    UpdateCheck check(settings, made);
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    QVERIFY(!check.checking());
}

void TestUpdateCheck::neverGoesBelowTheHighestSeen()
{
    settings.state.insert(seenPortable, QStringLiteral("0.2.66"));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.63"));
    QSignalSpy current(&check, &UpdateCheck::upToDate);
    QVERIFY(!offered(check));
    QCOMPARE(current.count(), 1);
    QCOMPARE(check.decide(false, true).why, QStringLiteral("older-than-seen"));
    QCOMPARE(settings.state.value(seenPortable), QStringLiteral("0.2.66"));
}

void TestUpdateCheck::keepsTheHighestVersionTheOlderManifestShowed()
{
    // A copy that read khandaq-desktop-update.json before and saw 0.2.66 there is not taken back to
    // 0.2.65 by a khandaq-update.json served from before it.
    settings.highestSeen.insert(portableKey, QStringLiteral("0.2.66"));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy current(&check, &UpdateCheck::upToDate);
    QVERIFY(!offered(check));
    QCOMPARE(current.count(), 1);
    QCOMPARE(check.decide(false, true).why, QStringLiteral("older-than-seen"));
    QCOMPARE(settings.state.value(seenPortable), QStringLiteral("0.2.66"));
    // What the older manifest kept stays as it was, for a copy of the older version on this computer.
    QCOMPARE(settings.highestSeen.value(portableKey), QStringLiteral("0.2.66"));

    // Each channel by its own: what the package saw never holds the folder back.
    settings = FakeUpdateSettings{};
    settings.highestSeen.insert(debKey, QStringLiteral("0.2.70"));
    UpdateCheck folder(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(folder));
    QCOMPARE(settings.state.value(seenPortable), QStringLiteral("0.2.65"));
}

void TestUpdateCheck::refusesAManifestOlderThanOneSeen()
{
    // Signed by the key, and older than a manifest this copy has verified: served again, it would
    // hold back the newer release, or bring back the older bytes of a version.
    settings.state.insert(QStringLiteral("serial"), QString::number(release.serial + 1));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(check));
    QCOMPARE(failed.count(), 1);
    QVERIFY(!check.hasOffer());
    QCOMPARE(settings.state.value(QStringLiteral("serial")), QString::number(release.serial + 1));
    QVERIFY(!settings.state.contains(seenPortable));
    QCOMPARE(settings.lastCheck, qint64{0});
}

void TestUpdateCheck::takesTheSameManifestAgain()
{
    settings.state.insert(QStringLiteral("serial"), QString::number(release.serial));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    QCOMPARE(settings.state.value(QStringLiteral("serial")), QString::number(release.serial));
}

void TestUpdateCheck::asksOnlyWhetherTheManifestChanged()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    QCOMPARE(server->requests.size(), 2);

    // The next check names the signed serial of the file it holds, as an HTTP date, and nothing more.
    Answer unchanged = answer(304, QByteArray());
    server->answers.insert(manifestPath, unchanged);
    settings.state.insert(QStringLiteral("fetchedAt"), QStringLiteral("1"));
    QVERIFY(offered(check));
    QCOMPARE(server->requests.size(), 3);
    const QByteArray asked = server->requests.last();
    QVERIFY2(asked.contains("\r\nIf-Modified-Since: Wed, 03 Dec 2025 00:00:00 GMT\r\n"), asked.constData());
    QVERIFY(!asked.toLower().contains("if-none-match"));
    // The file it holds counts as fetched now.
    QVERIFY(settings.state.value(QStringLiteral("fetchedAt")).toLongLong() > 1);
    QCOMPARE(check.entry()->version, QStringLiteral("0.2.65"));

    // A changed file comes whole, with its signature.
    release.serial += 3600;
    release.portable = QStringLiteral("0.2.66");
    serve(release);
    QSignalSpy available(&check, &UpdateCheck::updateAvailable);
    QVERIFY(offered(check));
    QCOMPARE(server->requests.size(), 5);
    QCOMPARE(check.entry()->version, QStringLiteral("0.2.66"));
    QCOMPARE(settings.state.value(seenPortable), QStringLiteral("0.2.66"));

    // A 304 to a copy that holds no file is not an answer.
    settings = FakeUpdateSettings{};
    QDir(temp->filePath(QStringLiteral("cache"))).removeRecursively();
    server->answers.insert(manifestPath, unchanged);
    UpdateCheck fresh(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&fresh, &UpdateCheck::updateCheckFailed);
    QVERIFY(!offered(fresh));
    QCOMPARE(failed.count(), 1);
}

void TestUpdateCheck::keepsTheVerifiedManifestAcrossStarts()
{
    {
        UpdateCheck first(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
        QVERIFY(offered(first));
        first.later(QStringLiteral("regular"));
    }
    const int asked = server->requests.size();
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.firstCheckEarliestMs = 60 * 1000;
    made.firstCheckLatestMs = 60 * 1000;
    UpdateCheck again(settings, made);
    QSignalSpy available(&again, &UpdateCheck::updateAvailable);
    // Read again from the disk and verified, before any request.
    QVERIFY(again.entry());
    QCOMPARE(again.entry()->version, QStringLiteral("0.2.65"));
    QVERIFY(again.hasOffer());
    // Later holds across the start.
    QCOMPARE(again.decide(false, false).why, QStringLiteral("later"));
    again.start();
    QCOMPARE(available.count(), 1);
    QCOMPARE(server->requests.size(), asked);
    // The seed is made once.
    const QString seed = settings.state.value(QStringLiteral("seed"));
    UpdateCheck third(settings, made);
    QCOMPARE(settings.state.value(QStringLiteral("seed")), seed);
}

void TestUpdateCheck::dropsAKeptManifestThatChanged()
{
    {
        UpdateCheck first(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
        QVERIFY(offered(first));
    }
    const QString kept = temp->filePath(QStringLiteral("cache/khandaq-update.json"));
    QFile file(kept);
    QVERIFY(file.open(QIODevice::ReadWrite));
    QByteArray bytes = file.readAll();
    bytes.replace("0.2.65", "0.2.95");
    QVERIFY(file.seek(0));
    QCOMPARE(file.write(bytes), qint64{bytes.size()});
    file.close();
    UpdateCheck again(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(!again.entry());
    QVERIFY(!again.hasOffer());
    QVERIFY(!QFileInfo::exists(kept));
    // And the next check asks for the file whole.
    QVERIFY(offered(again));
    const QByteArray asked = server->requests.at(server->requests.size() - 2);
    QVERIFY2(asked.startsWith("GET /downloads/khandaq-update.json "), asked.constData());
    QVERIFY2(!asked.toLower().contains("if-modified-since"), asked.constData());
}

void TestUpdateCheck::checksOnlyReleaseBuilds()
{
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.running = UpdateManifest::running(QStringLiteral("Nightly"), QStringLiteral("v0.2.64-3-gabc1234"));
    UpdateCheck check(settings, made);
    QCOMPARE(check.supported(), UpdateEndpoint::qaBuild());
    if (UpdateEndpoint::qaBuild()) {
        return;
    }
    QSignalSpy started(&check, &UpdateCheck::checkStarted);
    check.checkForUpdate();
    QTest::qWait(200);
    QCOMPARE(started.count(), 0);
    QVERIFY(server->requests.isEmpty());
    QCOMPARE(check.decide(false, true).why, QStringLiteral("no-manifest"));

    // Nor a copy of a kind the releases are not made for.
    UpdateCheck none(settings, setup(UpdatePlatform::Kind::None, "v0.2.64"));
    QVERIFY(!none.supported());
}

void TestUpdateCheck::sendsNothingWithoutAUsableProxy()
{
    settings.proxy = QNetworkProxy(QNetworkProxy::Socks5Proxy, QString(), 9050);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    check.checkForUpdate();
    QCOMPARE(failed.count(), 1);
    QTest::qWait(100);
    QVERIFY(server->requests.isEmpty());

    QNetworkProxy route;
    QVERIFY(!UpdateNetwork::route(QNetworkProxy(QNetworkProxy::HttpProxy, QStringLiteral("proxy"), 0), route));
    QVERIFY(!UpdateNetwork::route(QNetworkProxy(QNetworkProxy::DefaultProxy), route));
    // KHANDAQ (NET-02, docs/NETWORK.md rules 47 and 49): every proxy Tox holds the network for holds the requests
    // too: no address one can be at, or one too long for toxcore.
    for (const QString& unusable :
         {QStringLiteral("  "), QStringLiteral("0.0.0.0"), QStringLiteral("::"), QStringLiteral("224.0.0.1"),
          QStringLiteral("ff02::1"), QString(256, QLatin1Char('a'))}) {
        QVERIFY2(!UpdateNetwork::route(QNetworkProxy(QNetworkProxy::Socks5Proxy, unusable, 9050), route),
                 qPrintable(unusable.left(16)));
        QVERIFY2(!UpdateNetwork::route(QNetworkProxy(QNetworkProxy::HttpProxy, unusable, 3128), route),
                 qPrintable(unusable.left(16)));
    }
    QVERIFY(UpdateNetwork::route(
        QNetworkProxy(QNetworkProxy::HttpProxy, QStringLiteral("proxy.example"), 3128), route));
    QVERIFY(UpdateNetwork::route(QNetworkProxy(QNetworkProxy::Socks5Proxy, QStringLiteral("127.0.0.1"), 9050), route));
    QCOMPARE(route.type(), QNetworkProxy::Socks5Proxy);
    // The proxy looks the name up.
    QVERIFY(route.capabilities() & QNetworkProxy::HostNameLookupCapability);
    QVERIFY(UpdateNetwork::route(QNetworkProxy(QNetworkProxy::NoProxy), route));
    QCOMPARE(route.type(), QNetworkProxy::NoProxy);
}

void TestUpdateCheck::checksAgainOnlyAfterADay()
{
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.firstCheckEarliestMs = 50;
    made.firstCheckLatestMs = 100;
    made.recheckMs = 100;

    // With the switch off nothing is asked, ever.
    settings.checkUpdates = false;
    {
        UpdateCheck check(settings, made);
        check.start();
        check.activated();
        QTest::qWait(500);
        QVERIFY(server->requests.isEmpty());
    }

    // On: once soon after the start, whenever the last check was; then not again within the day.
    settings.checkUpdates = true;
    settings.lastCheck = QDateTime::currentSecsSinceEpoch() - 60;
    UpdateCheck check(settings, made);
    QSignalSpy available(&check, &UpdateCheck::updateAvailable);
    check.start();
    QTRY_COMPARE_WITH_TIMEOUT(available.count(), 1, 5000);
    QTest::qWait(500);
    QCOMPARE(server->requests.size(), 2);
    QCOMPARE(available.count(), 1);

    // A day after the last check that went through, the next hourly look asks again: only whether
    // the file changed.
    settings.lastCheck = QDateTime::currentSecsSinceEpoch() - 24 * 60 * 60 - 1;
    QTRY_COMPARE_WITH_TIMEOUT(available.count(), 2, 5000);
    QCOMPARE(server->requests.size(), 4);
    // A clock set back puts the last check in the future: that counts as a day gone too.
    settings.lastCheck = QDateTime::currentSecsSinceEpoch() + 24 * 60 * 60;
    QTRY_COMPARE_WITH_TIMEOUT(available.count(), 3, 5000);
}

void TestUpdateCheck::waitsLongerAfterAFailedCheck()
{
    server->answers.insert(manifestPath, answer(503, "busy"));
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.firstCheckEarliestMs = 20;
    made.firstCheckLatestMs = 20;
    made.recheckMs = 50;
    made.retrySeconds = 6 * 60 * 60;
    clockNow = 2000000000;
    UpdateCheck check(settings, made);
    QSignalSpy failed(&check, &UpdateCheck::updateCheckFailed);
    check.start();
    QTRY_COMPARE_WITH_TIMEOUT(failed.count(), 1, 5000);
    // Not every hour while it fails.
    QTest::qWait(400);
    QCOMPARE(failed.count(), 1);
    QCOMPARE(server->requests.size(), 1);
    // Still within 6 h less 30 %.
    clockNow += 4 * 60 * 60;
    QTest::qWait(300);
    QCOMPARE(server->requests.size(), 1);
    // Past 6 h and 30 %.
    clockNow += 4 * 60 * 60;
    QTRY_COMPARE_WITH_TIMEOUT(failed.count(), 2, 5000);
}

void TestUpdateCheck::checksSoonAfterTheWindowComesForward()
{
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    made.firstCheckEarliestMs = 60 * 1000;
    made.firstCheckLatestMs = 60 * 1000;
    made.activatedEarliestMs = 20;
    made.activatedLatestMs = 40;
    // Not before the schedule runs.
    UpdateCheck check(settings, made);
    QSignalSpy available(&check, &UpdateCheck::updateAvailable);
    check.activated();
    QTest::qWait(200);
    QVERIFY(server->requests.isEmpty());
    check.start();
    // Within the day: coming forward asks nothing.
    settings.lastCheck = QDateTime::currentSecsSinceEpoch() - 60;
    check.activated();
    QTest::qWait(200);
    QVERIFY(server->requests.isEmpty());
    // A day on: many activations, one check.
    settings.lastCheck = 0;
    check.activated();
    check.activated();
    QTRY_COMPARE_WITH_TIMEOUT(available.count(), 1, 5000);
    QTest::qWait(200);
    QCOMPARE(server->requests.size(), 2);
}

void TestUpdateCheck::laterHidesTheVersionForTheInterval()
{
    clockNow = 2000000000;
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    QSignalSpy changed(&check, &UpdateCheck::changed);
    check.later(QStringLiteral("regular"));
    QCOMPARE(changed.count(), 1);
    QCOMPARE(settings.state.value(QStringLiteral("later.linux.portable")),
             QStringLiteral("0.2.65 %1").arg(clockNow + 72 * 3600));
    QCOMPARE(check.decide(false, false).why, QStringLiteral("later"));
    QVERIFY(check.laterHolds());
    // Asked for, it shows all the same.
    QCOMPARE(UpdatePolicy::actionName(check.decide(false, true).action), QStringLiteral("prompt"));
    // The window showed in this run, and Later still holds for the band.
    check.markShown();
    QCOMPARE(check.decide(false, false).why, QStringLiteral("session"));
    QVERIFY(check.laterHolds());
    // Once the interval is over, it comes again (in the next run).
    clockNow += 72 * 3600;
    QVERIFY(!check.laterHolds());
    // A newer version is offered at once.
    clockNow -= 3600;
    release.serial += 60;
    release.portable = QStringLiteral("0.2.66");
    serve(release);
    QVERIFY(offered(check));
    QVERIFY(!check.laterHolds());
}

void TestUpdateCheck::requiresOnlyWhileTheManifestIsFresh()
{
    clockNow = 2000000000;
    release.kind = QStringLiteral("important");
    release.minimum = QJsonObject{{QStringLiteral("version"), QStringLiteral("0.2.65")},
                                  {QStringLiteral("reason"), QStringLiteral("security")}};
    serve(release);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdatePolicy::Decision decided = check.decide(false, false);
    QCOMPARE(UpdatePolicy::actionName(decided.action), QStringLiteral("required"));
    QCOMPARE(decided.reason, QStringLiteral("security"));
    // Never in the middle of a call, a recording or a transfer.
    decided = check.decide(true, false);
    QCOMPARE(UpdatePolicy::actionName(decided.action), QStringLiteral("badge"));
    QCOMPARE(decided.why, QStringLiteral("required-busy"));
    // Later does nothing to it.
    check.later(QStringLiteral("important"));
    QCOMPARE(check.decide(false, false).why, QStringLiteral("required"));
    // A week without a fetch that went through: no block, an important window (Later, pressed a
    // week ago, is long over).
    clockNow += 7 * 24 * 3600 + 1;
    decided = check.decide(false, false);
    QCOMPARE(UpdatePolicy::actionName(decided.action), QStringLiteral("prompt"));
    QCOMPARE(decided.kind, QStringLiteral("important"));
    QVERIFY(decided.reason.isEmpty());
    // A minimum without its reason blocks nobody: the entry stays an offer.
    clockNow = 2000000000;
    release.serial += 60;
    release.minimum.remove(QStringLiteral("reason"));
    serve(release);
    UpdateCheck::Setup made = setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64");
    FakeUpdateSettings other;
    UpdateCheck plain(other, made);
    QVERIFY(offered(plain));
    QVERIFY(!plain.entry()->hasMinimum);
    QCOMPARE(UpdatePolicy::actionName(plain.decide(false, false).action), QStringLiteral("prompt"));
}

void TestUpdateCheck::leavesOutsideTheRolloutUntilAsked()
{
    release.rollout = 0;
    serve(release);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    // About still says what is out: Check now and Update see past the rollout.
    QVERIFY(offered(check));
    QCOMPARE(check.decide(false, false).why, QStringLiteral("rollout"));
    QCOMPARE(UpdatePolicy::actionName(check.decide(false, false).action), QStringLiteral("none"));
    QCOMPARE(UpdatePolicy::actionName(check.decide(false, true).action), QStringLiteral("prompt"));
}

void TestUpdateCheck::keepsTheVerifiedDownload()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(check.offer());
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Downloading);
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Manual);
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::None);
    QCOMPARE(installer.percent(), 100);
    const QString file = installer.file();
    QCOMPARE(QFileInfo(file).fileName(), QStringLiteral("khandaq-linux-x86_64-portable.tar.gz"));
    QCOMPARE(QFileInfo(file).dir().dirName(), QStringLiteral("0.2.65"));
    QFile kept(file);
    QVERIFY(kept.open(QIODevice::ReadOnly));
    QCOMPARE(kept.readAll(), artifact());
    QVERIFY(!QFileInfo::exists(file + QStringLiteral(".part")));
    // Nothing is started for a copy left to the person.
    QCOMPARE(quit.count(), 0);
    QVERIFY(installer.command().isEmpty());
}

void TestUpdateCheck::reusesAVerifiedDownload()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    const UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64");
    const QString folder = QDir(made.downloads).filePath(QStringLiteral("0.2.65"));
    QVERIFY(QDir().mkpath(folder));
    QFile ready(QDir(folder).filePath(QStringLiteral("khandaq-linux-x86_64-portable.tar.gz")));
    QVERIFY(ready.open(QIODevice::WriteOnly));
    QCOMPARE(ready.write(artifact()), qint64{3000});
    ready.close();
    const int before = server->requests.size();
    UpdateInstaller installer(settings, made);
    installer.install(check.offer());
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Manual);
    QCOMPARE(server->requests.size(), before);
}

void TestUpdateCheck::deletesADownloadThatIsNotTheSignedFile()
{
    QByteArray other = artifact();
    other[1500] = static_cast<char>(other.at(1500) ^ 0x01);
    server->answers.insert(portablePath, answer(200, other));
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Failed);
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::Integrity);
    QVERIFY(!QFileInfo::exists(installer.file()));
    QVERIFY(!QFileInfo::exists(installer.file() + QStringLiteral(".part")));
}

void TestUpdateCheck::stopsADownloadLargerThanTheManifestSays()
{
    Answer longer = answer(200, artifact() + QByteArray(64 * 1024, 'x'));
    server->answers.insert(portablePath, longer);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Failed);
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::Integrity);
    QVERIFY(!QFileInfo::exists(installer.file() + QStringLiteral(".part")));
}

void TestUpdateCheck::saysWhenTheDownloadFails()
{
    server->answers.remove(portablePath);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Failed);
    QCOMPARE(installer.failure(), UpdateInstaller::Failure::Download);
    // Asked again, it tries again.
    server->answers.insert(portablePath, answer(200, artifact()));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Manual);
}

void TestUpdateCheck::stopsWhenAsked()
{
    Answer slow = answer(200, artifact().left(100));
    slow.announced = 3000;
    slow.hold = true;
    server->answers.insert(portablePath, slow);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QTRY_VERIFY_WITH_TIMEOUT(installer.percent() > 0, 5000);
    QVERIFY(QFileInfo::exists(installer.file() + QStringLiteral(".part")));
    installer.cancel();
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Idle);
    QTRY_VERIFY_WITH_TIMEOUT(!QFileInfo::exists(installer.file() + QStringLiteral(".part")), 5000);
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Idle);
}

void TestUpdateCheck::givesTheCommandForAPackage()
{
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.63"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63"));
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Manual);
    QString quoted = installer.file();
    quoted.replace(QStringLiteral("'"), QStringLiteral("'\\''"));
    QCOMPARE(installer.command(), QStringLiteral("sudo apt install '") + quoted + QStringLiteral("'"));
}

void TestUpdateCheck::cleansUpEarlierDownloads()
{
    const UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64");
    const QDir downloads(made.downloads);
    for (const char* name : {"0.2.63/a.tar.gz", "0.2.64/a.tar.gz", "0.2.65/a.tar.gz", "0.2.65/a.tar.gz.part",
                             "other/b.part", "other/keep.txt"}) {
        const QString path = downloads.filePath(QString::fromLatin1(name));
        QVERIFY(QDir().mkpath(QFileInfo(path).absolutePath()));
        QFile file(path);
        QVERIFY(file.open(QIODevice::WriteOnly));
    }
    UpdateInstaller installer(settings, made);
    installer.cleanUp();
    QVERIFY(!downloads.exists(QStringLiteral("0.2.63")));
    QVERIFY(!downloads.exists(QStringLiteral("0.2.64")));
    QVERIFY(downloads.exists(QStringLiteral("0.2.65/a.tar.gz")));
    QVERIFY(!downloads.exists(QStringLiteral("0.2.65/a.tar.gz.part")));
    QVERIFY(!downloads.exists(QStringLiteral("other/b.part")));
    QVERIFY(downloads.exists(QStringLiteral("other/keep.txt")));
}

/** The clean-up comes a few seconds after the start; Update may have been pressed by then. */
void TestUpdateCheck::cleanUpSparesADownloadUnderWay()
{
    Answer slow = answer(200, artifact().left(100));
    slow.announced = 3000;
    slow.hold = true;
    server->answers.insert(portablePath, slow);
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxPortable, "v0.2.64"));
    QVERIFY(offered(check));
    UpdateInstaller installer(settings, installSetup(UpdatePlatform::Kind::LinuxPortable, "0.2.64"));
    installer.install(check.offer());
    QTRY_VERIFY_WITH_TIMEOUT(installer.percent() > 0, 5000);
    const QString part = installer.file() + QStringLiteral(".part");
    QVERIFY(QFileInfo::exists(part));
    installer.cleanUp();
    QVERIFY(QFileInfo::exists(part));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Downloading);
    installer.cancel();
    QTRY_VERIFY_WITH_TIMEOUT(!QFileInfo::exists(part), 5000);
}

/** KHANDAQ (task 15): the Linux package, after the person's yes, with pkexec and apt-get. */
void TestUpdateCheck::installsThePackageWithPkexec()
{
#ifdef Q_OS_WIN
    QSKIP("pkexec installs the .deb on Linux; the pkexec of the test is a shell script, which Windows does not run");
#endif
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.63"));
    QVERIFY(offered(check));
    UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63");
    const QString tools = temp->filePath(QStringLiteral("tools"));
    made.pkexec = pkexecIn(tools, 0);
    made.aptGet = QStringLiteral("/usr/bin/apt-get");
    UpdateInstaller installer(settings, made);
    QSignalSpy restart(&installer, &UpdateInstaller::restartRequested);
    QSignalSpy quit(&installer, &UpdateInstaller::quitRequested);
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QTRY_COMPARE_WITH_TIMEOUT(installer.stage(), UpdateInstaller::Stage::Restarting, 5000);
    QCOMPARE(restart.count(), 1);
    QCOMPARE(quit.count(), 0);
    QFile args(QDir(tools).filePath(QStringLiteral("pkexec-args")));
    QVERIFY(args.open(QIODevice::ReadOnly));
    // One argument each, the path of the checked file among them as it is.
    QCOMPARE(QString::fromUtf8(args.readAll()),
             QStringLiteral("/usr/bin/apt-get\ninstall\n-y\n") + installer.file() + QLatin1Char('\n'));
    QVERIFY(installer.command().isEmpty());
}

void TestUpdateCheck::saysWhatPkexecAnswered()
{
#ifdef Q_OS_WIN
    QSKIP("pkexec installs the .deb on Linux; the pkexec of the test is a shell script, which Windows does not run");
#endif
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.63"));
    QVERIFY(offered(check));
    const struct
    {
        int code;
        UpdateInstaller::Stage stage;
        UpdateInstaller::Failure failure;
        bool command;
    } cases[] = {
        // The person said no.
        {126, UpdateInstaller::Stage::Failed, UpdateInstaller::Failure::Declined, false},
        // No agent of polkit to ask with: the command to copy, as before.
        {127, UpdateInstaller::Stage::Manual, UpdateInstaller::Failure::None, true},
        // apt-get failed: what happened, and the command too.
        {100, UpdateInstaller::Stage::Failed, UpdateInstaller::Failure::Install, true},
    };
    int round = 0;
    for (const auto& one : cases) {
        UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63");
        made.pkexec = pkexecIn(temp->filePath(QStringLiteral("tools%1").arg(round++)), one.code);
        UpdateInstaller installer(settings, made);
        QSignalSpy restart(&installer, &UpdateInstaller::restartRequested);
        installer.install(check.offer());
        QVERIFY(finished(installer));
        QTRY_COMPARE_WITH_TIMEOUT(installer.stage(), one.stage, 5000);
        QCOMPARE(installer.failure(), one.failure);
        QCOMPARE(!installer.command().isEmpty(), one.command);
        QCOMPARE(restart.count(), 0);
    }
    // No pkexec on the system: the command, as before.
    UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63");
    made.pkexec = temp->filePath(QStringLiteral("nowhere/pkexec"));
    UpdateInstaller installer(settings, made);
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Manual);
    QVERIFY(installer.command().startsWith(QStringLiteral("sudo apt install '")));
}

/**
 * KHANDAQ (task 15): what ends this run of the app (the package manager here; the Windows installer
 * and the helper go the same way) never starts during a call, a voice recording or a file transfer.
 * The verified file waits, and the update goes on by itself once nothing is busy.
 */
void TestUpdateCheck::waitsWhileBusy()
{
#ifdef Q_OS_WIN
    QSKIP("pkexec installs the .deb on Linux; the pkexec of the test is a shell script, which Windows does not run");
#endif
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.63"));
    QVERIFY(offered(check));
    UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63");
    const QString tools = temp->filePath(QStringLiteral("tools"));
    made.pkexec = pkexecIn(tools, 0);
    bool busy = true;
    made.busy = [&busy] { return busy; };
    UpdateInstaller installer(settings, made);
    QSignalSpy restart(&installer, &UpdateInstaller::restartRequested);
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    // Still busy: nothing moves.
    installer.resume();
    QTest::qWait(300);
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    QVERIFY(!QFileInfo::exists(QDir(tools).filePath(QStringLiteral("pkexec-args"))));
    QCOMPARE(restart.count(), 0);
    // Pressed again while it waits: one update.
    installer.install(check.offer());
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    // The call ended.
    busy = false;
    installer.resume();
    QTRY_COMPARE_WITH_TIMEOUT(installer.stage(), UpdateInstaller::Stage::Restarting, 5000);
    QCOMPARE(restart.count(), 1);
    QVERIFY(QFileInfo::exists(QDir(tools).filePath(QStringLiteral("pkexec-args"))));
}

void TestUpdateCheck::stopsAnUpdateThatWaits()
{
#ifdef Q_OS_WIN
    QSKIP("pkexec installs the .deb on Linux; the pkexec of the test is a shell script, which Windows does not run");
#endif
    UpdateCheck check(settings, setup(UpdatePlatform::Kind::LinuxDeb, "v0.2.63"));
    QVERIFY(offered(check));
    UpdateInstaller::Setup made = installSetup(UpdatePlatform::Kind::LinuxDeb, "0.2.63");
    const QString tools = temp->filePath(QStringLiteral("tools"));
    made.pkexec = pkexecIn(tools, 0);
    made.busy = [] { return true; };
    UpdateInstaller installer(settings, made);
    installer.install(check.offer());
    QVERIFY(finished(installer));
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    // The clean-up a few seconds after the start leaves it alone.
    installer.cleanUp();
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Waiting);
    installer.cancel();
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Idle);
    installer.resume();
    QTest::qWait(200);
    QCOMPARE(installer.stage(), UpdateInstaller::Stage::Idle);
    QVERIFY(!QFileInfo::exists(QDir(tools).filePath(QStringLiteral("pkexec-args"))));
}

QTEST_GUILESS_MAIN(TestUpdateCheck)
#include "updatecheck_test.moc"
