/*
    Copyright © 2014-2019 by The qTox Project Contributors

    This file is part of qTox, a Qt-based graphical interface for Tox.

    qTox is libre software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    qTox is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with qTox.  If not, see <http://www.gnu.org/licenses/>.
*/

#include "src/net/updatecheck.h"

#include "src/core/toxoptions.h"
#include "src/net/sshsig.h"
#include "src/persistence/iupdatesettings.h"

#include <QCoreApplication>
#include <QDateTime>
#include <QDebug>
#include <QDir>
#include <QFile>
#include <QLocale>
#include <QNetworkReply>
#include <QOperatingSystemVersion>
#include <QRandomGenerator>
#include <QSaveFile>

#include <utility>

namespace {
constexpr qint64 daySeconds = 24 * 60 * 60;
} // namespace

namespace UpdateNetwork {

QNetworkRequest request(const QUrl& url)
{
    QNetworkRequest request(url);
    request.setHeader(QNetworkRequest::UserAgentHeader, QStringLiteral("Khandaq"));
    // Qt would send the language of the system.
    request.setRawHeader("Accept-Language", "*");
    // The bytes as they are on the server: what is hashed and counted against the limits.
    request.setRawHeader("Accept-Encoding", "identity");
    request.setAttribute(QNetworkRequest::RedirectPolicyAttribute,
                         QNetworkRequest::ManualRedirectPolicy);
    request.setAttribute(QNetworkRequest::CookieLoadControlAttribute, QNetworkRequest::Manual);
    request.setAttribute(QNetworkRequest::CookieSaveControlAttribute, QNetworkRequest::Manual);
    request.setAttribute(QNetworkRequest::CacheLoadControlAttribute,
                         QNetworkRequest::AlwaysNetwork);
    request.setAttribute(QNetworkRequest::CacheSaveControlAttribute, false);
    return request;
}

bool route(const QNetworkProxy& configured, QNetworkProxy& out)
{
    switch (configured.type()) {
    case QNetworkProxy::NoProxy:
        out = QNetworkProxy(QNetworkProxy::NoProxy);
        return true;
    case QNetworkProxy::Socks5Proxy:
    case QNetworkProxy::HttpProxy:
        // KHANDAQ (NET-02, docs/NETWORK.md rules 47 and 49): unusable as Tox finds it, by the same rule.
        if (ToxOptions::proxyFault(configured.hostName(), configured.port())
            != ToxOptions::ProxyFault::None) {
            return false;
        }
        out = configured;
        // The proxy looks the name up, so khandaq.org never reaches the resolver of the computer.
        out.setCapabilities(out.capabilities() | QNetworkProxy::HostNameLookupCapability);
        return true;
    default:
        return false;
    }
}

} // namespace UpdateNetwork

namespace {
constexpr char cacheName[] = "khandaq-update.json";
constexpr char cacheSignatureName[] = "khandaq-update.json.sig";
constexpr int seedSize = 32;

/** The system as the manifest's minOs names it, "major.minor.micro"; null where it names none. */
QString systemVersion()
{
#if defined(Q_OS_WIN) || defined(Q_OS_MACOS)
    const QOperatingSystemVersion system = QOperatingSystemVersion::current();
    QString text = QString::number(system.majorVersion());
    if (system.minorVersion() >= 0) {
        text += QLatin1Char('.') + QString::number(system.minorVersion());
        if (system.microVersion() >= 0) {
            text += QLatin1Char('.') + QString::number(system.microVersion());
        }
    }
    return text;
#else
    return QString();
#endif
}

QByteArray readSmall(const QString& path, int limit)
{
    QFile file(path);
    if (!file.open(QIODevice::ReadOnly)) {
        return {};
    }
    const QByteArray bytes = file.read(limit + 1);
    return bytes.size() > limit ? QByteArray() : bytes;
}

bool writeSmall(const QString& path, const QByteArray& bytes)
{
    QSaveFile file(path);
    return file.open(QIODevice::WriteOnly) && file.write(bytes) == bytes.size() && file.commit();
}

/** The HTTP date of a serial, which is the UTC second the file was written. */
QByteArray httpDate(qint64 serial)
{
    return QLocale::c()
        .toString(QDateTime::fromSecsSinceEpoch(serial, Qt::UTC),
                  QStringLiteral("ddd, dd MMM yyyy hh:mm:ss 'GMT'"))
        .toLatin1();
}
} // namespace

UpdateCheck::Setup UpdateCheck::Setup::forThisCopy(const QString& cacheDir)
{
    Setup made;
    made.manifest = UpdateEndpoint::manifestUrl();
    made.layout = UpdatePlatform::detect(QCoreApplication::applicationDirPath());
    // The tag as a UTF-16 literal: scripts/generate-desktop-update-manifest.py reads the version
    // a download carries from it.
    made.running = UpdateManifest::running(QStringLiteral(GIT_DESCRIBE_EXACT),
                                           QStringLiteral(GIT_DESCRIBE));
    made.keys = UpdateEndpoint::trustedKeys();
    made.cacheDir = cacheDir;
    made.os = systemVersion();
    return made;
}

UpdateCheck::UpdateCheck(IUpdateSettings& settings_, Setup setup_, QObject* parent)
    : QObject(parent)
    , settings{settings_}
    , setup{std::move(setup_)}
{
    qInfo() << "Khandaq is running version:" << GIT_DESCRIBE;
    hourly.setInterval(setup.recheckMs);
    connect(&hourly, &QTimer::timeout, this, &UpdateCheck::tick);
    afterActivation.setSingleShot(true);
    connect(&afterActivation, &QTimer::timeout, this, [this] {
        if (settings.getCheckUpdates() && due()) {
            checkForUpdate();
        }
    });
    if (supported()) {
        restore();
    }
}

UpdateCheck::~UpdateCheck()
{
    // A reply still on its way must not come back to a check that is being destroyed. Read once
    // into a plain pointer: GCC's -Wnull-dereference, an error in strict builds, cannot tell that
    // a second read of a QPointer is not null.
    if (QNetworkReply* const reply = current.data()) {
        reply->disconnect(this);
        reply->abort();
    }
}

bool UpdateCheck::supported() const
{
    const bool build =
        setup.running.release || (UpdateEndpoint::qaBuild() && setup.running.known);
    return build && setup.layout.kind != UpdatePlatform::Kind::None && !setup.keys.isEmpty();
}

const UpdatePlatform::Layout& UpdateCheck::layout() const
{
    return setup.layout;
}

QString UpdateCheck::platform() const
{
    return UpdatePlatform::platformOf(setup.layout.kind);
}

QString UpdateCheck::channel() const
{
    return UpdatePlatform::channelOf(setup.layout.kind);
}

UpdateManifest::Version UpdateCheck::runningVersion() const
{
    return setup.running.version;
}

QUrl UpdateCheck::manifestUrl() const
{
    return setup.manifest;
}

qint64 UpdateCheck::now() const
{
    return setup.clock ? setup.clock() : QDateTime::currentSecsSinceEpoch();
}

QString UpdateCheck::stateKey(const char* what) const
{
    return QLatin1String(what) + QLatin1Char('.') + platform() + QLatin1Char('.') + channel();
}

void UpdateCheck::restore()
{
    // The install's own random bytes for the rollout, made once and never sent anywhere.
    seed = QByteArray::fromHex(settings.getUpdateState(QStringLiteral("seed")).toLatin1());
    if (seed.size() != seedSize) {
        seed.resize(seedSize);
        QRandomGenerator::system()->fillRange(reinterpret_cast<quint32*>(seed.data()),
                                              seedSize / static_cast<int>(sizeof(quint32)));
        settings.setUpdateState(QStringLiteral("seed"), QString::fromLatin1(seed.toHex()));
        settings.saveGlobal();
    }
    if (setup.cacheDir.isEmpty()) {
        return;
    }
    QDir cache(setup.cacheDir);
    const QByteArray manifest = readSmall(cache.filePath(QLatin1String(cacheName)), setup.manifestLimit);
    const QByteArray signature =
        readSmall(cache.filePath(QLatin1String(cacheSignatureName)), setup.signatureLimit);
    if (manifest.isEmpty() && signature.isEmpty()) {
        return;
    }
    // Verified again at every start: a file changed on the disk is dropped, as is one older than the
    // serial verified before.
    UpdatePolicy::Manifest read;
    const qint64 seenSerial = settings.getUpdateState(QStringLiteral("serial")).toLongLong();
    if (!verify(manifest, signature, read) || !UpdatePolicy::serialOk(read.serial, seenSerial)) {
        qWarning() << "Update check: the kept manifest does not verify, it is dropped";
        cache.remove(QLatin1String(cacheName));
        cache.remove(QLatin1String(cacheSignatureName));
        return;
    }
    verified = true;
    latest = read;
    latestBytes = manifest;
    latestSignature = signature;
    bool known = false;
    const qint64 kept = settings.getUpdateState(QStringLiteral("fetchedAt")).toLongLong(&known);
    // The time of a fetch belongs to the file it fetched.
    fetchedAt = known && read.serial == seenSerial ? kept : -1;
    qInfo() << "Update check: the kept manifest" << read.serial << "verifies";
}

void UpdateCheck::start()
{
    if (!supported()) {
        qInfo() << "Update check: not in this build or this copy (version" << GIT_DESCRIBE_EXACT
                << "platform" << UpdatePlatform::key(setup.layout.kind) << ")";
        return;
    }
    const int delayMs =
        QRandomGenerator::global()->bounded(setup.firstCheckEarliestMs, setup.firstCheckLatestMs + 1);
    QTimer::singleShot(delayMs, this, [this] {
        if (settings.getCheckUpdates()) {
            checkForUpdate();
        }
    });
    hourly.start();
    if (verified) {
        // What the kept file offers is said at once (About); the window waits for its moment.
        if (hasOffer()) {
            emit updateAvailable(entry()->version);
        }
        emit changed();
    }
}

void UpdateCheck::tick()
{
    // Later runs out and a kept file grows old by the clock alone: the window may be due.
    emit changed();
    if (settings.getCheckUpdates() && due()) {
        checkForUpdate();
    }
}

void UpdateCheck::activated()
{
    if (!supported() || !hourly.isActive() || checking() || afterActivation.isActive()
        || !settings.getCheckUpdates() || !due()) {
        return;
    }
    afterActivation.start(
        QRandomGenerator::global()->bounded(setup.activatedEarliestMs, setup.activatedLatestMs + 1));
}

bool UpdateCheck::due() const
{
    const qint64 at = now();
    // A clock set back puts the last check in the future: that is a day gone as well.
    const qint64 since = at - settings.getUpdateLastCheck();
    if (since >= 0 && since < daySeconds) {
        return false;
    }
    const qint64 sinceFailure = at - failedAt;
    return failedAt < 0 || sinceFailure < 0 || sinceFailure >= retryAfter;
}

void UpdateCheck::checkForUpdate()
{
    if (!supported() || checking()) {
        return;
    }
    QNetworkProxy proxy;
    if (!UpdateNetwork::route(settings.getProxy(), proxy)) {
        qInfo() << "Update check: skipped, the proxy in the settings has no address or port";
        emit updateCheckFailed();
        return;
    }
    manager.setProxy(proxy);
    stage = Stage::Manifest;
    emit checkStarted();
    // Only the file this copy verified is asked about, by its own signed serial: every copy that
    // holds it asks alike.
    fetch(setup.manifest, setup.manifestLimit, verified ? httpDate(latest.serial) : QByteArray());
}

bool UpdateCheck::checking() const
{
    return stage != Stage::Idle;
}

UpdatePolicy::Situation UpdateCheck::situation(bool busy, bool manual) const
{
    UpdatePolicy::Situation made;
    made.manifest = verified ? &latest : nullptr;
    made.fetchedAt = fetchedAt;
    made.now = now();
    made.platform = platform();
    made.channel = supported() ? channel() : QString();
    made.running = UpdateManifest::toString(setup.running.version);
    made.os = setup.os;
    made.seed = seed;
    made.highestSeen = settings.getUpdateState(stateKey("seen"));
    // "axis until", for the one version Later was last pressed for.
    const QString put = settings.getUpdateState(stateKey("later"));
    const int space = put.indexOf(QLatin1Char(' '));
    if (space > 0) {
        made.laterUntil.insert(put.left(space), put.mid(space + 1).toLongLong());
    }
    made.shownThisSession = shown;
    made.busy = busy;
    made.manual = manual;
    return made;
}

UpdatePolicy::Decision UpdateCheck::decide(bool busy, bool manual) const
{
    return UpdatePolicy::decide(situation(busy, manual));
}

bool UpdateCheck::laterHolds() const
{
    UpdatePolicy::Situation asked = situation(false, false);
    asked.shownThisSession = false;
    return UpdatePolicy::decide(asked).why == QLatin1String("later");
}

const UpdatePolicy::Entry* UpdateCheck::entry() const
{
    if (!verified) {
        return nullptr;
    }
    const auto group = latest.platforms.constFind(platform());
    if (group == latest.platforms.constEnd()) {
        return nullptr;
    }
    const auto found = group->channels.constFind(channel());
    return found == group->channels.constEnd() ? nullptr : &found.value();
}

bool UpdateCheck::hasOffer() const
{
    const UpdatePolicy::Action action = decide(false, true).action;
    return action == UpdatePolicy::Action::Prompt || action == UpdatePolicy::Action::Required;
}

UpdateManifest::Entry UpdateCheck::offer() const
{
    UpdateManifest::Entry download;
    const UpdatePolicy::Entry* const found = hasOffer() ? entry() : nullptr;
    if (found) {
        UpdateManifest::parseVersion(found->version, download.version);
        download.file = found->file;
        download.size = found->size;
        download.sha256 = QByteArray::fromHex(found->sha256.toLatin1());
    }
    return download;
}

void UpdateCheck::later(const QString& kind)
{
    const UpdatePolicy::Entry* const found = entry();
    if (!found) {
        return;
    }
    const qint64 until = UpdatePolicy::laterUntil(kind, found->remindHours, now());
    settings.setUpdateState(stateKey("later"),
                            UpdatePolicy::axisText(platform(), found->axis) + QLatin1Char(' ')
                                + QString::number(until));
    settings.saveGlobal();
    qInfo() << "Update: Later for" << found->version << "until" << until;
    emit changed();
}

void UpdateCheck::markShown()
{
    shown = true;
}

void UpdateCheck::fetch(const QUrl& url, int limit, const QByteArray& ifModifiedSince)
{
    QNetworkRequest request = UpdateNetwork::request(url);
    if (!ifModifiedSince.isEmpty()) {
        request.setRawHeader("If-Modified-Since", ifModifiedSince);
    }
    QNetworkReply* const reply = manager.get(request);
    current = reply;
    // A server that never answers, or answers a byte at a time, ends here.
    QTimer::singleShot(setup.timeoutMs, reply, &QNetworkReply::abort);
    // Neither a body announced as larger than the limit nor one that grows past it is read.
    connect(reply, &QNetworkReply::metaDataChanged, reply, [reply, limit] {
        const QVariant length = reply->header(QNetworkRequest::ContentLengthHeader);
        if (length.isValid() && length.toLongLong() > limit) {
            reply->abort();
        }
    });
    connect(reply, &QNetworkReply::readyRead, reply, [reply, limit] {
        if (reply->bytesAvailable() > limit) {
            reply->abort();
        }
    });
    connect(reply, &QNetworkReply::finished, this, [this, reply, limit] { finished(reply, limit); });
}

void UpdateCheck::finished(QNetworkReply* reply, int limit)
{
    reply->deleteLater();
    current.clear();
    const int status = reply->attribute(QNetworkRequest::HttpStatusCodeAttribute).toInt();
    if (stage == Stage::Manifest && status == 304 && verified
        && reply->error() == QNetworkReply::NoError) {
        stage = Stage::Idle;
        concludeUnchanged();
        return;
    }
    if (reply->error() != QNetworkReply::NoError || status != 200) {
        fail(QStringLiteral("%1 answered %2 (%3)")
                 .arg(reply->url().toString(), QString::number(status), reply->errorString()));
        return;
    }
    const QByteArray body = reply->read(limit + 1);
    if (body.size() > limit) {
        fail(QStringLiteral("%1 is larger than %2 bytes")
                 .arg(reply->url().toString(), QString::number(limit)));
        return;
    }
    if (stage == Stage::Manifest) {
        manifestBody = body;
        stage = Stage::Signature;
        fetch(UpdateEndpoint::signatureUrl(setup.manifest), setup.signatureLimit);
        return;
    }
    stage = Stage::Idle;
    conclude(manifestBody, body);
}

bool UpdateCheck::verify(const QByteArray& manifest, const QByteArray& signature,
                         UpdatePolicy::Manifest& out) const
{
    // The signature first: not one byte of an unsigned manifest is read as JSON.
    bool genuine = false;
    for (const QByteArray& key : setup.keys) {
        if (SshSig::verify(manifest, signature, key, QByteArray(UpdatePolicy::signatureNameSpace))) {
            genuine = true;
            break;
        }
    }
    return genuine && UpdatePolicy::read(manifest, out);
}

void UpdateCheck::conclude(const QByteArray& manifest, const QByteArray& signature)
{
    UpdatePolicy::Manifest read;
    if (!verify(manifest, signature, read)) {
        fail(QStringLiteral("the manifest is not signed by the release key, or not one the app reads"));
        return;
    }
    // A manifest older than one verified before carries the release key's signature all the same:
    // served again, by a stale cache or by whoever would keep the apps from hearing of a newer
    // release. It is refused, and nothing of it is kept.
    const qint64 seenSerial = settings.getUpdateState(QStringLiteral("serial")).toLongLong();
    if (!UpdatePolicy::serialOk(read.serial, seenSerial)) {
        fail(QStringLiteral("the signed manifest %1 is older than %2, verified before")
                 .arg(read.serial)
                 .arg(seenSerial));
        return;
    }
    for (const QString& dropped : read.dropped) {
        qWarning() << "Update check: passed over" << dropped;
    }
    verified = true;
    latest = read;
    latestBytes = manifest;
    latestSignature = signature;
    if (!setup.cacheDir.isEmpty() && QDir().mkpath(setup.cacheDir)) {
        const QDir cache(setup.cacheDir);
        // The signature last: a file without its own is dropped at the next start.
        if (!writeSmall(cache.filePath(QLatin1String(cacheName)), manifest)
            || !writeSmall(cache.filePath(QLatin1String(cacheSignatureName)), signature)) {
            qWarning() << "Update check: cannot keep the manifest in" << setup.cacheDir;
        }
    }
    keep(now());
    report();
}

void UpdateCheck::concludeUnchanged()
{
    // The file this copy verified before, and verified again at its start: fetched now.
    qInfo() << "Update check: the manifest" << latest.serial << "has not changed";
    keep(now());
    report();
}

void UpdateCheck::keep(qint64 when)
{
    fetchedAt = when;
    failedAt = -1;
    settings.setUpdateState(QStringLiteral("serial"), QString::number(latest.serial));
    settings.setUpdateState(QStringLiteral("fetchedAt"), QString::number(when));
    settings.setUpdateLastCheck(when);
    // The highest version of this channel a verified manifest has shown: an old signed file served
    // again never takes anyone back. What the older manifest (/1) showed counts too.
    if (const UpdatePolicy::Entry* const found = entry()) {
        UpdatePolicy::Axis highest = found->axis;
        for (const QString& kept : {settings.getUpdateState(stateKey("seen")),
                                    settings.getUpdateHighestSeen(UpdatePlatform::key(setup.layout.kind))}) {
            UpdatePolicy::Axis seen;
            if (UpdatePolicy::parseVersion(kept, seen) && UpdatePolicy::compare(seen, highest) > 0) {
                highest = seen;
            }
        }
        settings.setUpdateState(stateKey("seen"), UpdatePolicy::axisText(platform(), highest));
    }
    settings.saveGlobal();
}

void UpdateCheck::report()
{
    if (hasOffer()) {
        const QString version = entry()->version;
        qInfo() << "Update check: Khandaq" << version << "is available for" << platform() << channel();
        emit updateAvailable(version);
    } else {
        qInfo() << "Update check:" << decide(false, true).why << "for" << platform() << channel();
        emit upToDate();
    }
    emit changed();
}

void UpdateCheck::fail(const QString& why)
{
    stage = Stage::Idle;
    failedAt = now();
    // 6 h give or take 30 %: computers that went offline together do not come back together.
    const qint64 spread = setup.retrySeconds * 3 / 10;
    retryAfter = setup.retrySeconds - spread
                 + static_cast<qint64>(QRandomGenerator::global()->bounded(
                     static_cast<quint32>(2 * spread + 1)));
    qWarning() << "Update check failed:" << why;
    emit updateCheckFailed();
}
