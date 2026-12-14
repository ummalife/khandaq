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

#pragma once

#include "src/net/updatemanifest.h"
#include "src/net/updateplatform.h"
#include "src/net/updatepolicy.h"

#include <QByteArray>
#include <QNetworkAccessManager>
#include <QNetworkProxy>
#include <QNetworkRequest>
#include <QObject>
#include <QPointer>
#include <QTimer>
#include <QUrl>
#include <QVector>

#include <functional>

class IUpdateSettings;
class QNetworkReply;

/** How every request of the update is made, the check and the download alike. */
namespace UpdateNetwork {

/**
 * A GET that says nothing about who asks: "Khandaq" as the user agent with no version, a fixed
 * Accept-Language in place of the system's, no cookies kept or sent, no cache, and no redirect
 * followed (a redirect is an answer the check refuses).
 */
QNetworkRequest request(const QUrl& url);

/**
 * The route through the proxy of the profile, as Tox takes it. A proxy that cannot be used (docs/NETWORK.md rule 47,
 * ToxOptions::proxyFault: no address, the unspecified or a multicast one, one too long, port 0) holds every request:
 * nothing is sent at all (false), never a direct connection that would bypass it (rule 49).
 */
bool route(const QNetworkProxy& configured, QNetworkProxy& out);

} // namespace UpdateNetwork

/**
 * KHANDAQ (0.2.66): asks khandaq.org whether a newer desktop release is out, and believes the answer
 * only once the release key's signature over it verifies.
 *
 * KHANDAQ (task 15): the file is the update manifest of every platform, khandaq-update.json
 * (docs/UPDATES.md), in the namespace of its own; the older khandaq-desktop-update.json stays for the
 * desktops before this one, and is never read here. The last verified file and its signature are
 * kept beside the settings and verified again at every start: the next check asks for the file only
 * if it changed (If-Modified-Since of its signed serial, the same for everyone who holds it, and
 * nothing else), so an unchanged day costs one 304. decide says what the app does now with what
 * the file names for this copy's channel (UpdatePolicy::decide); the window is the app's.
 *
 * A release build (one made from an exact tag) of a platform that has downloads checks 60 to 180 s
 * after it starts, then every hour and 3 to 10 s after the window comes forward asks itself whether
 * a day has passed since the last check that went through (or about six hours since one that
 * failed), while the switch in About is on; Check now asks at once. A check is one or two small
 * GETs, the manifest and its signature (128 KiB and 4 KiB at most, 30 s each), through the proxy of
 * the profile. What it finds is only offered: nothing is downloaded or installed until the person
 * asks.
 */
class UpdateCheck : public QObject
{
    Q_OBJECT

public:
    /** Everything a check depends on; forThisCopy is the one the app uses, tests make their own. */
    struct Setup
    {
        QUrl manifest;
        UpdatePlatform::Layout layout;
        UpdateManifest::Running running;
        QVector<QByteArray> keys;
        /** Where the last verified manifest and its signature are kept; empty keeps none. */
        QString cacheDir;
        /** The system, as minOs is compared with it ("10.0.19045", "14.5.0"); null where the
         * manifest names none (Linux). */
        QString os;
        int timeoutMs = 30 * 1000;
        int manifestLimit = UpdatePolicy::manifestLimit;
        int signatureLimit = UpdatePolicy::signatureLimit;
        /** The first check comes this long after the start, at random within the range, so that
         * computers that start together do not all ask at once. */
        int firstCheckEarliestMs = 60 * 1000;
        int firstCheckLatestMs = 180 * 1000;
        /** How often the check asks itself whether a day has passed since the last one. */
        int recheckMs = 60 * 60 * 1000;
        /** After the window comes forward, a check that is due waits this long, at random. */
        int activatedEarliestMs = 3 * 1000;
        int activatedLatestMs = 10 * 1000;
        /** After a check that failed, the next automatic one comes this long later, give or take
         * 30 %, so that a computer offline asks a few times a day and not every hour. */
        qint64 retrySeconds = 6 * 60 * 60;
        /** Seconds since the epoch; the tests turn it. */
        std::function<qint64()> clock;

        static Setup forThisCopy(const QString& cacheDir);
    };

    UpdateCheck(IUpdateSettings& settings, Setup setup, QObject* parent = nullptr);
    ~UpdateCheck() override;

    /** This build and this copy update at all: a release build (or a QA build) of a platform a
     * release is published for. */
    bool supported() const;
    const UpdatePlatform::Layout& layout() const;
    /** "windows", "macos" or "linux", and the channel of this copy ("installer", "zip", "deb",
     * "portable"). */
    QString platform() const;
    QString channel() const;
    /** The version this build counts itself as. */
    UpdateManifest::Version runningVersion() const;
    /** The address of the manifest; downloads are named beside it. */
    QUrl manifestUrl() const;
    /** Starts the schedule. */
    void start();
    /** Checks now, unless a check is already running; Check now in About works with the switch
     * off too, as the person asks for it. */
    void checkForUpdate();
    /** The window came forward: a check that is due runs a few seconds later. */
    void activated();
    bool checking() const;

    /** What the app does now, for this copy, with the last verified manifest. busy: a call, a
     * voice recording or a file transfer; manual: the person asked (Check now, Update). */
    UpdatePolicy::Decision decide(bool busy, bool manual) const;
    /** The entry of this copy's channel in the last verified manifest; null for none. */
    const UpdatePolicy::Entry* entry() const;
    /** A version the person can update to now when they ask: decide(false, true) offers one. */
    bool hasOffer() const;
    /** What the installer downloads for it. */
    UpdateManifest::Entry offer() const;
    /** Later for the version on offer: no window for it until the interval of its kind is over. */
    void later(const QString& kind);
    /** The window was shown in this run. */
    void markShown();
    /** Later holds for the version on offer, whether or not the window showed in this run. */
    bool laterHolds() const;

signals:
    void checkStarted();
    void updateAvailable(const QString& version);
    void upToDate();
    void updateCheckFailed();
    /** What decide says may have changed: a check concluded, or an hour went by. */
    void changed();

private:
    enum class Stage
    {
        Idle,
        Manifest,
        Signature,
    };

    UpdatePolicy::Situation situation(bool busy, bool manual) const;
    void restore();
    void tick();
    /** A day since the last check that went through, and the wait after a failed one is over. */
    bool due() const;
    qint64 now() const;
    QString stateKey(const char* what) const;
    void fetch(const QUrl& url, int limit, const QByteArray& ifModifiedSince = QByteArray());
    void finished(QNetworkReply* reply, int limit);
    bool verify(const QByteArray& manifest, const QByteArray& signature,
                UpdatePolicy::Manifest& out) const;
    void conclude(const QByteArray& manifest, const QByteArray& signature);
    void concludeUnchanged();
    void keep(qint64 fetchedAt);
    void report();
    void fail(const QString& why);

    IUpdateSettings& settings;
    const Setup setup;
    QNetworkAccessManager manager;
    QPointer<QNetworkReply> current;
    QTimer hourly;
    QTimer afterActivation;
    Stage stage = Stage::Idle;
    QByteArray manifestBody;
    /** The last verified manifest, as read and as its bytes. */
    bool verified = false;
    UpdatePolicy::Manifest latest;
    QByteArray latestBytes;
    QByteArray latestSignature;
    /** When it was last fetched and verified; -1 for never. */
    qint64 fetchedAt = -1;
    QByteArray seed;
    bool shown = false;
    /** When the last check of this run failed, and how long the next automatic one waits; -1 for
     * none. */
    qint64 failedAt = -1;
    qint64 retryAfter = 0;
};
