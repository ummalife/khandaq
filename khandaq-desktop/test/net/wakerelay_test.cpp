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

#include "src/net/wakerelay.h"

#include "test/net/wakeserver.h"

#include <QCryptographicHash>
#include <QDir>
#include <QElapsedTimer>
#include <QFile>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QProcess>
#include <QSslKey>
#include <QStandardPaths>
#include <QTemporaryDir>
#include <QtTest/QtTest>

#include <memory>

#ifndef KHANDAQ_WAKE_VECTORS
#error "KHANDAQ_WAKE_VECTORS names tools/wake/wake_vectors.json (cmake/Testing.cmake)"
#endif
#ifndef KHANDAQ_WAKE_TLS_SERVER
#error "KHANDAQ_WAKE_TLS_SERVER names test/net/wake_tls_server.py (cmake/Testing.cmake)"
#endif

namespace {
QJsonObject vectors()
{
    QFile file(QStringLiteral(KHANDAQ_WAKE_VECTORS));
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    return QJsonDocument::fromJson(file.readAll()).object();
}

/** The SHA-256 pins of Android's network_security_config.xml for push.khandaq.org, except YE1 (Android only). */
const QStringList androidRootPins{QStringLiteral("C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M="),
                                  QStringLiteral("diGVwiVYbubAI3RW4hB9xU8e/CH2GnkuvVFZE8zmgzI="),
                                  QStringLiteral("sCkq5UWXjg+7mKu9lMhhYF5bGLsy7VI/UNW3tccdR7w=")};

struct Answer
{
    int status = -2;
    QNetworkReply::NetworkError error = QNetworkReply::NoError;
};

/** Sends one wake and waits for its answer. */
Answer wake(WakeRelay& relay, const Air::Wake::Address& address, const QString& sender, int waitMs = 15000)
{
    auto answer = std::make_shared<Answer>();
    auto done = std::make_shared<bool>(false);
    if (!relay.send(address, sender, [answer, done](int status, QNetworkReply::NetworkError error) {
            answer->status = status;
            answer->error = error;
            *done = true;
        })) {
        // Nothing went.
        Answer none;
        none.status = -3;
        return none;
    }
    QElapsedTimer clock;
    clock.start();
    while (!*done && clock.elapsed() < waitMs) {
        QTest::qWait(10);
    }
    return *answer;
}

Air::Wake::Address routeAddress()
{
    Air::Wake::Address address;
    address.route = true;
    address.id = QStringLiteral("0123456789abcdef0123456789abcdef");
    address.cap = QStringLiteral("Qk3vN0b1Xc8sY2pL7tR5wE9uI4oA6zD1fG3hJ5kM7n0");
    return address;
}

const QString ourKey = QStringLiteral("7E5A6B1C2D3E4F50617283940A1B2C3D4E5F60718293A4B5C6D7E8F901122334");

WakeRelay::Setup localSetup(const QUrl& url)
{
    WakeRelay::Setup setup;
    setup.url = url;
    setup.proxy = [] { return QNetworkProxy(QNetworkProxy::NoProxy); };
    setup.unixSeconds = [] { return qint64{1765700000}; };
    return setup;
}

QString spkiPin(const QSslCertificate& certificate)
{
    return QString::fromLatin1(
        QCryptographicHash::hash(certificate.publicKey().toDer(), QCryptographicHash::Sha256).toBase64());
}

/** Runs openssl in folder; false when it is not here or fails. */
bool openssl(const QString& folder, const QStringList& arguments)
{
    const QString program = QStandardPaths::findExecutable(QStringLiteral("openssl"));
    if (program.isEmpty()) {
        return false;
    }
    QProcess process;
    process.setWorkingDirectory(folder);
    process.start(program, arguments);
    return process.waitForFinished(60000) && process.exitStatus() == QProcess::NormalExit
           && process.exitCode() == 0;
}

/**
 * Two certification authorities of the test, A and B, and a certificate of 127.0.0.1 that A issued, made here for
 * this run and never kept: nothing in the repository holds a key.
 */
bool makeCertificates(const QString& folder)
{
    QFile config(folder + QStringLiteral("/test.cnf"));
    if (!config.open(QIODevice::WriteOnly)) {
        return false;
    }
    config.write("[req]\ndistinguished_name = name\n[name]\n"
                 "[authority]\nbasicConstraints = critical, CA:TRUE\nkeyUsage = critical, keyCertSign, cRLSign\n"
                 "subjectKeyIdentifier = hash\n"
                 "[leaf]\nbasicConstraints = critical, CA:FALSE\n"
                 "keyUsage = critical, digitalSignature, keyEncipherment\n"
                 "extendedKeyUsage = serverAuth\nsubjectAltName = IP:127.0.0.1, DNS:localhost\n"
                 "authorityKeyIdentifier = keyid\n");
    config.close();
    const QString cnf = QStringLiteral("test.cnf");
    for (const QString& name : {QStringLiteral("a"), QStringLiteral("b")}) {
        if (!openssl(folder, {QStringLiteral("req"), QStringLiteral("-x509"), QStringLiteral("-newkey"),
                              QStringLiteral("rsa:2048"), QStringLiteral("-nodes"), QStringLiteral("-keyout"),
                              name + QStringLiteral(".key"), QStringLiteral("-out"), name + QStringLiteral(".pem"),
                              QStringLiteral("-days"), QStringLiteral("30"), QStringLiteral("-subj"),
                              QStringLiteral("/CN=Khandaq wake test authority ") + name, QStringLiteral("-config"),
                              cnf, QStringLiteral("-extensions"), QStringLiteral("authority")})) {
            return false;
        }
    }
    return openssl(folder, {QStringLiteral("req"), QStringLiteral("-new"), QStringLiteral("-newkey"),
                            QStringLiteral("rsa:2048"), QStringLiteral("-nodes"), QStringLiteral("-keyout"),
                            QStringLiteral("leaf.key"), QStringLiteral("-out"), QStringLiteral("leaf.csr"),
                            QStringLiteral("-subj"), QStringLiteral("/CN=127.0.0.1"), QStringLiteral("-config"), cnf})
           && openssl(folder, {QStringLiteral("x509"), QStringLiteral("-req"), QStringLiteral("-in"),
                               QStringLiteral("leaf.csr"), QStringLiteral("-CA"), QStringLiteral("a.pem"),
                               QStringLiteral("-CAkey"), QStringLiteral("a.key"), QStringLiteral("-CAcreateserial"),
                               QStringLiteral("-out"), QStringLiteral("leaf.pem"), QStringLiteral("-days"),
                               QStringLiteral("30"), QStringLiteral("-extfile"), cnf, QStringLiteral("-extensions"),
                               QStringLiteral("leaf")});
}

/** The relay of wake_tls_server.py on 127.0.0.1, for as long as it lives. */
class TlsRelay
{
public:
    bool start(const QString& folder, int status)
    {
        const QString python = QStandardPaths::findExecutable(QStringLiteral("python3"));
        if (python.isEmpty()) {
            return false;
        }
        process.start(python, {QStringLiteral("-I"), QStringLiteral(KHANDAQ_WAKE_TLS_SERVER),
                               folder + QStringLiteral("/leaf.pem"), folder + QStringLiteral("/leaf.key"),
                               QString::number(status)});
        if (!process.waitForStarted(10000)) {
            return false;
        }
        while (port == 0 && process.waitForReadyRead(20000)) {
            take();
        }
        return port != 0;
    }

    ~TlsRelay()
    {
        if (process.state() != QProcess::NotRunning) {
            process.closeWriteChannel();
            if (!process.waitForFinished(5000)) {
                process.kill();
                process.waitForFinished(5000);
            }
        }
    }

    QUrl url(const QString& path) const
    {
        return QUrl(QStringLiteral("https://127.0.0.1:%1%2").arg(port).arg(path));
    }

    /** The requests it has served so far ("POST /wake"). */
    QStringList requests()
    {
        process.waitForReadyRead(300);
        take();
        return served;
    }

private:
    void take()
    {
        pending += process.readAllStandardOutput();
        int end;
        while ((end = pending.indexOf('\n')) >= 0) {
            const QString line = QString::fromUtf8(pending.left(end)).trimmed();
            pending.remove(0, end + 1);
            if (line.startsWith(QLatin1String("port "))) {
                port = line.mid(5).toInt();
            } else if (line.startsWith(QLatin1String("request "))) {
                served.append(line.mid(8));
            }
        }
    }

    QProcess process;
    QByteArray pending;
    QStringList served;
    int port = 0;
};
} // namespace

class TestWakeRelay : public QObject
{
    Q_OBJECT

private slots:
    void initTestCase();
    void theWakeIsThePostOfTheContract();
    void withoutASecretTheWakeGoesUnsigned();
    void theStatusOfTheRelayComesBack();
    void aRedirectIsNotFollowed();
    void anAnswerTooLongIsNone();
    void anAnswerThatGoesOnIsCutShort();
    void aRelayThatSaysNothingIsNoneInTime();
    void aProxyWithoutAnAddressSendsNothing();
    void theWakeGoesThroughTheProxyWithTheNameUnresolved();
    void theAnchorsAreThoseOfThePhonesUntilTheirDate();
    void onlyAChainToAnAnchorIsTaken();
    void theLiveRelayChainsToTheAnchors();

private:
    QJsonObject all;
};

void TestWakeRelay::initTestCase()
{
    all = vectors();
    QVERIFY2(!all.isEmpty(), KHANDAQ_WAKE_VECTORS);
}

void TestWakeRelay::theWakeIsThePostOfTheContract()
{
    const QJsonObject vector = all.value(QStringLiteral("requests")).toArray().at(0).toObject();
    WakeServer server;
    server.status = 200;
    WakeRelay::Setup setup = localSetup(server.url(QStringLiteral("/wake")));
    setup.secret = all.value(QStringLiteral("testSecret")).toString().toUtf8();
    setup.unixSeconds = [vector] { return static_cast<qint64>(vector.value(QStringLiteral("ts")).toDouble()); };
    WakeRelay relay(setup);
    Air::Wake::Address address;
    QVERIFY(Air::Wake::read(vector.value(QStringLiteral("text")).toString().toUtf8(), &address));
    const Answer answer = wake(relay, address, vector.value(QStringLiteral("sender")).toString());
    QCOMPARE(answer.status, 200);
    QCOMPARE(server.requests.size(), 1);
    const WakeServer::Request& request = server.requests.first();
    QCOMPARE(request.line, QByteArray("POST /wake HTTP/1.1"));
    QCOMPARE(request.body, vector.value(QStringLiteral("body")).toString().toUtf8());
    QCOMPARE(request.header("authorization"), vector.value(QStringLiteral("authorization")).toString().toLatin1());
    QCOMPARE(request.header("x-khandaq-ts"), QByteArray::number(vector.value(QStringLiteral("ts")).toInt()));
    QCOMPARE(request.header("content-type"), QByteArray("application/json; charset=utf-8"));
    QCOMPARE(request.header("user-agent"), QByteArray(Air::Wake::userAgent));
    QCOMPARE(request.header("accept-language"), QByteArray("*"));
    // Nothing else about who asks: no cookie, no referrer.
    QVERIFY(!request.has("cookie"));
    QVERIFY(!request.has("referer"));
    QVERIFY(relay.inFlight() == 0);
}

void TestWakeRelay::withoutASecretTheWakeGoesUnsigned()
{
    WakeServer server;
    server.status = 200;
    WakeRelay relay(localSetup(server.url(QStringLiteral("/wake"))));
    QCOMPARE(wake(relay, routeAddress(), ourKey).status, 200);
    QCOMPARE(server.requests.size(), 1);
    QVERIFY(!server.requests.first().has("authorization"));
    QVERIFY(!server.requests.first().has("x-khandaq-ts"));
}

void TestWakeRelay::theStatusOfTheRelayComesBack()
{
    for (const int status : {200, 400, 401, 403, 404, 410, 429, 500, 502}) {
        WakeServer server;
        server.status = status;
        WakeRelay relay(localSetup(server.url(QStringLiteral("/wake"))));
        const Answer answer = wake(relay, routeAddress(), ourKey);
        QCOMPARE(answer.status, status);
        QCOMPARE(answer.error, QNetworkReply::NoError);
    }
}

void TestWakeRelay::aRedirectIsNotFollowed()
{
    WakeServer server;
    server.status = 302;
    server.extraHeaders = "Location: /elsewhere\r\n";
    WakeRelay relay(localSetup(server.url(QStringLiteral("/wake"))));
    QCOMPARE(wake(relay, routeAddress(), ourKey).status, 302);
    QTest::qWait(300);
    QCOMPARE(server.requests.size(), 1);
}

void TestWakeRelay::anAnswerTooLongIsNone()
{
    WakeServer server;
    server.status = 200;
    server.body = QByteArray(20000, 'x');
    WakeRelay relay(localSetup(server.url(QStringLiteral("/wake"))));
    QCOMPARE(wake(relay, routeAddress(), ourKey).status, -1);
}

void TestWakeRelay::anAnswerThatGoesOnIsCutShort()
{
    // An answer that announces a hundred megabytes and keeps the connection open is let go once it is past the
    // limit, not read on until the time runs out.
    WakeServer server;
    server.status = 200;
    server.body = QByteArray(20000, 'x');
    server.announced = 100000000;
    server.holdOpen = true;
    WakeRelay::Setup setup = localSetup(server.url(QStringLiteral("/wake")));
    setup.timeoutMs = 20000;
    WakeRelay relay(setup);
    QElapsedTimer clock;
    clock.start();
    QCOMPARE(wake(relay, routeAddress(), ourKey, 25000).status, -1);
    QVERIFY2(clock.elapsed() < 10000, qPrintable(QString::number(clock.elapsed())));
    QCOMPARE(relay.inFlight(), 0);
}

void TestWakeRelay::aRelayThatSaysNothingIsNoneInTime()
{
    WakeServer server;
    server.silent = true;
    WakeRelay::Setup setup = localSetup(server.url(QStringLiteral("/wake")));
    setup.timeoutMs = 400;
    WakeRelay relay(setup);
    QElapsedTimer clock;
    clock.start();
    QCOMPARE(wake(relay, routeAddress(), ourKey, 5000).status, -1);
    QVERIFY(clock.elapsed() < 4000);
    QCOMPARE(relay.inFlight(), 0);
}

void TestWakeRelay::aProxyWithoutAnAddressSendsNothing()
{
    WakeServer server;
    server.status = 200;
    for (const QNetworkProxy::ProxyType type : {QNetworkProxy::Socks5Proxy, QNetworkProxy::HttpProxy}) {
        WakeRelay::Setup setup = localSetup(server.url(QStringLiteral("/wake")));
        setup.proxy = [type] { return QNetworkProxy(type, QString(), 0); };
        WakeRelay relay(setup);
        QCOMPARE(wake(relay, routeAddress(), ourKey).status, -3);
        QCOMPARE(relay.inFlight(), 0);
    }
    QTest::qWait(200);
    QCOMPARE(server.requests.size(), 0);
}

void TestWakeRelay::theWakeGoesThroughTheProxyWithTheNameUnresolved()
{
    // A proxy of the profile: our server answers CONNECT with nothing and closes.
    WakeServer proxy;
    proxy.closeOnConnect = true;
    WakeRelay::Setup setup = localSetup(QUrl(QStringLiteral("https://push.khandaq.org/wake")));
    setup.anchors = WakeRelay::anchorsOn(QDate(2026, 12, 14));
    const quint16 port = proxy.port();
    setup.proxy = [port] {
        return QNetworkProxy(QNetworkProxy::HttpProxy, QStringLiteral("127.0.0.1"), port);
    };
    WakeRelay relay(setup);
    QCOMPARE(wake(relay, routeAddress(), ourKey).status, -1);
    QCOMPARE(proxy.requests.size(), 1);
    // The relay's name went to the proxy as it is: this computer looked nothing up and went nowhere else.
    QCOMPARE(proxy.requests.first().line, QByteArray("CONNECT push.khandaq.org:443 HTTP/1.1"));
}

void TestWakeRelay::theAnchorsAreThoseOfThePhonesUntilTheirDate()
{
    QCOMPARE(WakeRelay::anchorsUntil, QDate(2027, 8, 1));
    const QList<QSslCertificate> anchors = WakeRelay::anchorsOn(QDate(2027, 7, 31));
    QCOMPARE(anchors.size(), 3);
    QStringList pins;
    for (const QSslCertificate& anchor : anchors) {
        QVERIFY(!anchor.isNull());
        pins.append(spkiPin(anchor));
    }
    pins.sort();
    QStringList expected = androidRootPins;
    expected.sort();
    QCOMPARE(pins, expected);
    // From their date the system's CAs, as on the phones.
    QVERIFY(WakeRelay::anchorsOn(QDate(2027, 8, 1)).isEmpty());
    // The configuration of a wake: TLS 1.2 or later, the peer verified, only the anchors.
    const QSslConfiguration tls = WakeRelay::tls(anchors);
    QCOMPARE(tls.protocol(), QSsl::TlsV1_2OrLater);
    QCOMPARE(tls.peerVerifyMode(), QSslSocket::VerifyPeer);
    QCOMPARE(tls.caCertificates(), anchors);
}

void TestWakeRelay::onlyAChainToAnAnchorIsTaken()
{
    QTemporaryDir folder;
    QVERIFY(folder.isValid());
    if (!makeCertificates(folder.path())) {
        QSKIP("openssl is not here to make the certificates of the test");
    }
    TlsRelay server;
    if (!server.start(folder.path(), 200)) {
        QSKIP("python3 is not here to run the relay of the test");
    }
    const QList<QSslCertificate> a = QSslCertificate::fromPath(folder.path() + QStringLiteral("/a.pem"));
    const QList<QSslCertificate> b = QSslCertificate::fromPath(folder.path() + QStringLiteral("/b.pem"));
    QCOMPARE(a.size(), 1);
    QCOMPARE(b.size(), 1);

    WakeRelay::Setup setup = localSetup(server.url(QStringLiteral("/wake")));
    // Anchored to B, a chain of A is refused before a byte of the wake goes.
    setup.anchors = b;
    {
        WakeRelay relay(setup);
        const Answer answer = wake(relay, routeAddress(), ourKey);
        QCOMPARE(answer.status, -1);
        QCOMPARE(answer.error, QNetworkReply::SslHandshakeFailedError);
    }
    // The phones' anchors refuse it as well.
    setup.anchors = WakeRelay::anchorsOn(QDate(2026, 12, 14));
    {
        WakeRelay relay(setup);
        QCOMPARE(wake(relay, routeAddress(), ourKey).error, QNetworkReply::SslHandshakeFailedError);
    }
    // No anchors: the system's CAs, which do not know A either; nothing is ever ignored.
    setup.anchors.clear();
    {
        WakeRelay relay(setup);
        QCOMPARE(wake(relay, routeAddress(), ourKey).error, QNetworkReply::SslHandshakeFailedError);
    }
    QVERIFY(server.requests().isEmpty());
    // Anchored to A: the wake goes.
    setup.anchors = a;
    {
        WakeRelay relay(setup);
        QCOMPARE(wake(relay, routeAddress(), ourKey).status, 200);
    }
    QCOMPARE(server.requests(), QStringList{QStringLiteral("POST /wake")});
}

void TestWakeRelay::theLiveRelayChainsToTheAnchors()
{
    // One GET of the relay's /health, which wakes nobody, and only when asked by KHANDAQ_TEST_LIVE_RELAY=1: an
    // ordinary ctest, here or on any other computer, sends nothing out.
    if (qEnvironmentVariable("KHANDAQ_TEST_LIVE_RELAY") != QLatin1String("1")) {
        QSKIP("the live relay only with KHANDAQ_TEST_LIVE_RELAY=1: one GET of push.khandaq.org/health");
    }
    QNetworkAccessManager manager;
    manager.setProxy(QNetworkProxy(QNetworkProxy::NoProxy));
    const auto get = [&manager](const QList<QSslCertificate>& anchors, QByteArray* body) {
        QNetworkRequest request(QUrl(QStringLiteral("https://push.khandaq.org/health")));
        request.setSslConfiguration(WakeRelay::tls(anchors));
        request.setAttribute(QNetworkRequest::RedirectPolicyAttribute, QNetworkRequest::ManualRedirectPolicy);
        QNetworkReply* const reply = manager.get(request);
        QSignalSpy finished(reply, &QNetworkReply::finished);
        finished.wait(20000);
        const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
        const QNetworkReply::NetworkError error = reply->error();
        if (body) {
            *body = reply->readAll();
        }
        reply->deleteLater();
        return std::make_pair(status, error);
    };
    QByteArray body;
    const auto live = get(WakeRelay::anchorsOn(QDate(2026, 12, 14)), &body);
    QCOMPARE(live.first, 200);
    QCOMPARE(QJsonDocument::fromJson(body).object().value(QStringLiteral("status")).toString(), QStringLiteral("ok"));
    // One GET and no more. A refusal of other anchors is onlyAChainToAnAnchorIsTaken's, on this computer: a second
    // request here, even with other anchors, would ride the connection the first left open (Qt keeps one per host,
    // whatever its TLS configuration) and reach the relay (14.12.2026).
}

QTEST_GUILESS_MAIN(TestWakeRelay)
#include "wakerelay_test.moc"
