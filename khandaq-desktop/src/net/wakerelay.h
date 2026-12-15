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

#pragma once

#include "src/model/air/airwake.h"

#include <QByteArray>
#include <QDate>
#include <QList>
#include <QNetworkAccessManager>
#include <QNetworkProxy>
#include <QNetworkReply>
#include <QNetworkRequest>
#include <QObject>
#include <QSslCertificate>
#include <QSslConfiguration>
#include <QUrl>

#include <functional>

/**
 * KHANDAQ (NOT-03, docs/WAKE.md sections 4, 5.5 and 5.6): one wake to the push relay, POST /wake with the body of
 * Air::Wake::body. It goes through the proxy of the profile or not at all, over TLS 1.2 or later, to the anchors of
 * the phones until their date; it follows no redirect, keeps no cookie, reads at most a few kilobytes of the answer
 * and gives up after a few seconds. Nothing of the request is logged here.
 */
class WakeRelay : public QObject
{
    Q_OBJECT

public:
    /** The day from which the anchors give way to the system's CAs, as on Android and iOS. */
    static const QDate anchorsUntil;

    struct Setup
    {
        /** Where a wake goes: https://push.khandaq.org/wake. */
        QUrl url;
        /** The only CAs a chain may end in; empty: the system's. */
        QList<QSslCertificate> anchors;
        /** The relay's signing secret; empty: the wake goes unsigned. */
        QByteArray secret;
        /** The proxy of the profile, as Tox takes it, read at each wake. */
        std::function<QNetworkProxy()> proxy;
        /** The clock of the signature, unix seconds. */
        std::function<qint64()> unixSeconds;
        int timeoutMs = 10000;
        int answerBytes = 8192;

        /**
         * The relay of this copy: push.khandaq.org, its anchors until anchorsUntil, the secret the build was
         * configured with. A Debug build may take another relay and its anchors from KHANDAQ_QA_WAKE_RELAY (the URL
         * of /wake) and KHANDAQ_QA_WAKE_ANCHORS (a PEM file), for a relay of its own on this computer.
         */
        static Setup forThisCopy(std::function<QNetworkProxy()> proxy);
    };

    /** The anchors of push.khandaq.org on this day: the three of iOS until anchorsUntil, none from then on. */
    static QList<QSslCertificate> anchorsOn(const QDate& day);
    /** The TLS of a wake: TLS 1.2 or later; with anchors, only chains that end in one of them. */
    static QSslConfiguration tls(const QList<QSslCertificate>& anchors);

    /** status: the HTTP status, -1 when none came; error: what went wrong, NoError when a status came. */
    using Done = std::function<void(int status, QNetworkReply::NetworkError error)>;

    explicit WakeRelay(Setup setup, QObject* parent = nullptr);
    /** A wake still in flight is dropped, and its done never runs. */
    ~WakeRelay() override;

    /** The request of a wake to address from sender, and its body, with a preview when there is one. */
    QNetworkRequest request(const Air::Wake::Address& address, const QString& sender, QByteArray* body,
                            const Air::Wake::Preview& preview = Air::Wake::Preview()) const;

    /**
     * Sends one wake; done runs once, on this thread, with its answer. False, with nothing sent and done never
     * run, when the proxy of the profile has no address or port.
     */
    bool send(const Air::Wake::Address& address, const QString& sender, Done done);
    /** The same, the wake carrying a preview of its event (docs/PUSH_PREVIEWS.md). */
    bool send(const Air::Wake::Address& address, const QString& sender, const Air::Wake::Preview& preview,
              Done done);

    /** The wakes sent whose answer has not come. */
    int inFlight() const;

private:
    Setup setup;
    QNetworkAccessManager manager;
    int running = 0;
};
