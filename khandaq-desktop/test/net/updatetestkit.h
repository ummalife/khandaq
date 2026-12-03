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

#include "src/net/updatepolicy.h"
#include "src/persistence/iupdatesettings.h"

#include <QByteArray>
#include <QCryptographicHash>
#include <QJsonArray>
#include <QJsonDocument>
#include <QJsonObject>
#include <QMap>
#include <QNetworkProxy>
#include <QString>

#include <sodium.h>

/**
 * KHANDAQ (task 15): signs update manifests in the tests as ssh-keygen -Y sign does (PROTOCOL.sshsig),
 * with a key made for the run and never kept, so that a test makes the manifest it needs. What the
 * app verifies is the same format; test/net/sshsig_test.cpp checks the app against signatures that
 * ssh-keygen itself made (tools/updates/sshsig_vectors.json).
 */
class UpdateTestSigner
{
public:
    UpdateTestSigner()
    {
        crypto_sign_keypair(reinterpret_cast<unsigned char*>(publicKey.data()),
                            reinterpret_cast<unsigned char*>(secretKey.data()));
    }

    ~UpdateTestSigner()
    {
        sodium_memzero(secretKey.data(), static_cast<size_t>(secretKey.size()));
    }

    /** The raw 32 bytes, as the app takes a trusted key. */
    QByteArray key() const
    {
        return publicKey;
    }

    QByteArray sign(const QByteArray& message,
                    const QByteArray& nameSpace = QByteArray(UpdatePolicy::signatureNameSpace)) const
    {
        const QByteArray digest = QCryptographicHash::hash(message, QCryptographicHash::Sha512);
        const QByteArray signedData = QByteArray("SSHSIG") + sshString(nameSpace) + sshString(QByteArray())
                                      + sshString("sha512") + sshString(digest);
        QByteArray raw(crypto_sign_BYTES, Qt::Uninitialized);
        crypto_sign_detached(reinterpret_cast<unsigned char*>(raw.data()), nullptr,
                             reinterpret_cast<const unsigned char*>(signedData.constData()),
                             static_cast<unsigned long long>(signedData.size()),
                             reinterpret_cast<const unsigned char*>(secretKey.constData()));
        const QByteArray blob = QByteArray("SSHSIG") + QByteArray::fromHex("00000001")
                                + sshString(sshString("ssh-ed25519") + sshString(publicKey))
                                + sshString(nameSpace) + sshString(QByteArray()) + sshString("sha512")
                                + sshString(sshString("ssh-ed25519") + sshString(raw));
        const QByteArray base64 = blob.toBase64();
        QByteArray armored("-----BEGIN SSH SIGNATURE-----\n");
        for (int at = 0; at < base64.size(); at += 70) {
            armored += base64.mid(at, 70) + '\n';
        }
        return armored + "-----END SSH SIGNATURE-----\n";
    }

private:
    static QByteArray sshString(const QByteArray& value)
    {
        const auto length = static_cast<quint32>(value.size());
        QByteArray out;
        out.append(static_cast<char>((length >> 24) & 0xff));
        out.append(static_cast<char>((length >> 16) & 0xff));
        out.append(static_cast<char>((length >> 8) & 0xff));
        out.append(static_cast<char>(length & 0xff));
        return out + value;
    }

    QByteArray publicKey{crypto_sign_PUBLICKEYBYTES, '\0'};
    QByteArray secretKey{crypto_sign_SECRETKEYBYTES, '\0'};
};

/**
 * One Linux release as the tests need it: the folder and the package of the two Linux channels, of
 * which the download is artifact() (3000 bytes).
 */
struct UpdateTestRelease
{
    qint64 serial = 1764720000;
    bool enabled = true;
    QString portable = QStringLiteral("0.2.65");
    QString deb = QStringLiteral("0.2.64");
    QString kind = QStringLiteral("regular");
    int rollout = 100;
    int remindHours = 72;
    /** For both channels, when set: {"version", "reason"}. */
    QJsonObject minimum;
    QString sha256 = QStringLiteral("f541874101876255b4baf3a739778d04cb9cba25ffa38b30bc1fb8b0701f2a45");
    qint64 size = 3000;

    QByteArray text() const
    {
        const auto entry = [this](const QString& version, const char* file) {
            QJsonObject made{{QStringLiteral("version"), version},
                             {QStringLiteral("released"), QStringLiteral("2026-12-03")},
                             {QStringLiteral("kind"), kind},
                             {QStringLiteral("rollout"), rollout},
                             {QStringLiteral("remindHours"), remindHours},
                             {QStringLiteral("notes"),
                              QJsonObject{{QStringLiteral("en"), QStringLiteral("Faster calls.\nFixes.")},
                                          {QStringLiteral("ru"), QStringLiteral("Быстрее звонки.\nИсправления.")},
                                          {QStringLiteral("ar"), QStringLiteral("مكالمات أسرع.\nإصلاحات.")},
                                          {QStringLiteral("zh-Hans"), QStringLiteral("通话更快。\n修复。")}}},
                             {QStringLiteral("notesUrl"), QStringLiteral("https://khandaq.org/changelog")},
                             {QStringLiteral("file"), QLatin1String(file)},
                             {QStringLiteral("size"), size},
                             {QStringLiteral("sha256"), sha256}};
            if (!minimum.isEmpty()) {
                made.insert(QStringLiteral("minimum"), minimum);
            }
            return made;
        };
        const QJsonObject linuxGroup{
            {QStringLiteral("enabled"), true},
            {QStringLiteral("channels"),
             QJsonObject{{QStringLiteral("deb"), entry(deb, "khandaq-messenger_amd64.deb")},
                         {QStringLiteral("portable"),
                          entry(portable, "khandaq-linux-x86_64-portable.tar.gz")}}}};
        const QJsonObject top{{QStringLiteral("schema"), QLatin1String(UpdatePolicy::schema)},
                              {QStringLiteral("serial"), serial},
                              {QStringLiteral("enabled"), enabled},
                              {QStringLiteral("platforms"), QJsonObject{{QStringLiteral("linux"), linuxGroup}}}};
        return QJsonDocument(top).toJson(QJsonDocument::Compact);
    }
};

namespace {
/** The settings the check and the installer read and keep, in memory. */
class FakeUpdateSettings : public IUpdateSettings
{
public:
    bool getCheckUpdates() const override
    {
        return checkUpdates;
    }
    QNetworkProxy getProxy() const override
    {
        return proxy;
    }
    qint64 getUpdateLastCheck() const override
    {
        return lastCheck;
    }
    void setUpdateLastCheck(qint64 secondsSinceEpoch) override
    {
        lastCheck = secondsSinceEpoch;
    }
    QString getUpdateHighestSeen(const QString& platform) const override
    {
        return highestSeen.value(platform);
    }
    void setUpdateHighestSeen(const QString& platform, const QString& version) override
    {
        highestSeen.insert(platform, version);
    }
    qint64 getUpdateManifestSerial() const override
    {
        return manifestSerial;
    }
    void setUpdateManifestSerial(qint64 serial) override
    {
        manifestSerial = serial;
    }
    QString getUpdateState(const QString& key) const override
    {
        return state.value(key);
    }
    void setUpdateState(const QString& key, const QString& value) override
    {
        state.insert(key, value);
    }
    void saveGlobal() override
    {
        ++saves;
    }

    bool checkUpdates = true;
    QNetworkProxy proxy{QNetworkProxy::NoProxy};
    qint64 lastCheck = 0;
    /** What the older manifest (/1) kept, by its platform key. */
    QMap<QString, QString> highestSeen;
    qint64 manifestSerial = 0;
    QMap<QString, QString> state;
    int saves = 0;
};
} // namespace
