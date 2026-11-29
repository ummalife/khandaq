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
#include <QDebug>
#include <QString>

namespace {
// KHANDAQ (29.11.2026, C11): logind's manager, on the system bus.
const char logindService[] = "org.freedesktop.login1";
const char logindPath[] = "/org/freedesktop/login1";
const char logindManager[] = "org.freedesktop.login1.Manager";
const char prepareForSleep[] = "PrepareForSleep";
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

public slots:
    void onPrepareForSleep(bool start)
    {
        if (!start) {
            emit woke();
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
#endif
};

SleepWatch::SleepWatch(QWidget& window)
    : QObject(&window)
    , source(new Source)
{
#ifdef KHANDAQ_LOGIND_WAKE
    auto* const logind = new LogindSleepSignal(this);
    connect(logind, &LogindSleepSignal::woke, this, &SleepWatch::woke);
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
    }
#endif
}

SleepWatch::~SleepWatch()
{
#ifdef KHANDAQ_LOGIND_WAKE
    if (source->logind != nullptr) {
        QDBusConnection::systemBus().disconnect(
            QLatin1String(logindService), QLatin1String(logindPath), QLatin1String(logindManager),
            QLatin1String(prepareForSleep), source->logind, SLOT(onPrepareForSleep(bool)));
    }
#endif
}

#ifdef KHANDAQ_LOGIND_WAKE
#include "sleepwatch_linux.moc"
#endif
