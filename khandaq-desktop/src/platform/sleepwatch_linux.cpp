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

#include "sleepwatch.h"

#include <QWidget>

#ifdef KHANDAQ_LOGIND_WAKE
#include <QDBusConnection>
#include <QDBusError>
#include <QDBusMessage>
#include <QDBusObjectPath>
#include <QDBusPendingCallWatcher>
#include <QDBusPendingReply>
#include <QDebug>
#include <QString>
#include <QStringList>
#include <QVariantMap>

namespace {
// KHANDAQ (29.11.2026, C11): logind's manager, on the system bus.
const char logindService[] = "org.freedesktop.login1";
const char logindPath[] = "/org/freedesktop/login1";
const char logindManager[] = "org.freedesktop.login1.Manager";
const char prepareForSleep[] = "PrepareForSleep";
// KHANDAQ (task 18, D3): this session at logind, its lock and its LockedHint.
const char logindSession[] = "org.freedesktop.login1.Session";
const char propertiesInterface[] = "org.freedesktop.DBus.Properties";
} // namespace

/**
 * KHANDAQ (29.11.2026, C11): logind's PrepareForSleep, true as the computer goes to sleep and false
 * once it woke. QtDBus calls a slot by its name.
 */
class LogindSleepSignal final : public QObject
{
    Q_OBJECT
public:
    explicit LogindSleepSignal(QObject* parent)
        : QObject(parent)
    {
    }

signals:
    void woke();
    void screenOff();
    void screenOn();

public slots:
    void onPrepareForSleep(bool start)
    {
        if (start) {
            emit screenOff();
        } else {
            emit woke();
        }
    }

    /** KHANDAQ (task 18, D3): loginctl lock-session, and what a desktop asks of logind when its screen locks. */
    void onLock()
    {
        emit screenOff();
    }

    void onUnlock()
    {
        emit screenOn();
    }

    /** A desktop that locks its screen sets LockedHint on its session (GNOME, KDE). */
    void onPropertiesChanged(const QString& interfaceName, const QVariantMap& changed, const QStringList&)
    {
        if (interfaceName != QLatin1String(logindSession) || !changed.contains(QStringLiteral("LockedHint"))) {
            return;
        }
        if (changed.value(QStringLiteral("LockedHint")).toBool()) {
            emit screenOff();
        } else {
            emit screenOn();
        }
    }
};
#endif

class SleepWatch::Source
{
public:
#ifdef KHANDAQ_LOGIND_WAKE
    /** The receiver of logind's signal, a child of the watch; null when the bus refused it. */
    LogindSleepSignal* logind = nullptr;
    /** The path of this session at logind; empty when logind named none. */
    QString sessionPath;
#endif
};

SleepWatch::SleepWatch(QWidget& window)
    : QObject(&window)
    , source(new Source)
{
#ifdef KHANDAQ_LOGIND_WAKE
    auto* const logind = new LogindSleepSignal(this);
    connect(logind, &LogindSleepSignal::woke, this, &SleepWatch::woke);
    connect(logind, &LogindSleepSignal::screenOff, this, &SleepWatch::screenOff);
    connect(logind, &LogindSleepSignal::screenOn, this, &SleepWatch::screenOn);
    QDBusConnection bus = QDBusConnection::systemBus();
    // Without a system bus, the bus refuses it. Without logind, or a Flatpak without its talk name,
    // the signal never comes.
    if (bus.connect(QLatin1String(logindService), QLatin1String(logindPath),
                    QLatin1String(logindManager), QLatin1String(prepareForSleep), logind,
                    SLOT(onPrepareForSleep(bool)))) {
        source->logind = logind;
    } else {
        qDebug() << "logind tells of no wake here:" << bus.lastError().message();
        delete logind;
        return;
    }
    // KHANDAQ (task 18, D3): the signals come from the session's own path, which "auto" names for this process
    // (its session, or the user's graphical one).
    // Asked without waiting: the window does not wait for the bus.
    QDBusMessage ask = QDBusMessage::createMethodCall(QLatin1String(logindService), QLatin1String(logindPath),
                                                      QLatin1String(logindManager), QStringLiteral("GetSession"));
    ask << QStringLiteral("auto");
    auto* const answer = new QDBusPendingCallWatcher(bus.asyncCall(ask), logind);
    Source* const kept = source.get();
    connect(answer, &QDBusPendingCallWatcher::finished, logind, [kept, logind](QDBusPendingCallWatcher* call) {
        call->deleteLater();
        const QDBusPendingReply<QDBusObjectPath> session = *call;
        if (session.isError()) {
            qDebug() << "logind names no session here: a locked screen is not seen:" << session.error().message();
            return;
        }
        kept->sessionPath = session.value().path();
        QDBusConnection system = QDBusConnection::systemBus();
        system.connect(QLatin1String(logindService), kept->sessionPath, QLatin1String(logindSession),
                       QStringLiteral("Lock"), logind, SLOT(onLock()));
        system.connect(QLatin1String(logindService), kept->sessionPath, QLatin1String(logindSession),
                       QStringLiteral("Unlock"), logind, SLOT(onUnlock()));
        system.connect(QLatin1String(logindService), kept->sessionPath, QLatin1String(propertiesInterface),
                       QStringLiteral("PropertiesChanged"), logind,
                       SLOT(onPropertiesChanged(QString, QVariantMap, QStringList)));
    });
#endif
}

SleepWatch::~SleepWatch()
{
#ifdef KHANDAQ_LOGIND_WAKE
    if (source->logind != nullptr) {
        QDBusConnection bus = QDBusConnection::systemBus();
        bus.disconnect(QLatin1String(logindService), QLatin1String(logindPath), QLatin1String(logindManager),
                       QLatin1String(prepareForSleep), source->logind, SLOT(onPrepareForSleep(bool)));
        if (!source->sessionPath.isEmpty()) {
            bus.disconnect(QLatin1String(logindService), source->sessionPath, QLatin1String(logindSession),
                           QStringLiteral("Lock"), source->logind, SLOT(onLock()));
            bus.disconnect(QLatin1String(logindService), source->sessionPath, QLatin1String(logindSession),
                           QStringLiteral("Unlock"), source->logind, SLOT(onUnlock()));
            bus.disconnect(QLatin1String(logindService), source->sessionPath, QLatin1String(propertiesInterface),
                           QStringLiteral("PropertiesChanged"), source->logind,
                           SLOT(onPropertiesChanged(QString, QVariantMap, QStringList)));
        }
    }
#endif
}

#ifdef KHANDAQ_LOGIND_WAKE
#include "sleepwatch_linux.moc"
#endif
