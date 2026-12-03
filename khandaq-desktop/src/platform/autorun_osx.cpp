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

#include "src/platform/autorun.h"
#include "src/persistence/settings.h"
#include <QCoreApplication>
#include <QDir>
#include <QFile>
#include <QSettings>
#include <QStandardPaths>
#include <QStringList>

namespace {
const char agentLabel[] = "org.khandaq.messenger.autorun";

/** The program that runs now, which the agent starts. */
QString getProgram()
{
    return QDir::cleanPath(QCoreApplication::applicationDirPath() + QDir::separator() + "khandaq");
}

QString getAutorunFile()
{
    return QDir::cleanPath(QStandardPaths::writableLocation(QStandardPaths::HomeLocation)
            + QDir::separator() + "Library" + QDir::separator() + "LaunchAgents"
            + QDir::separator() + "org.khandaq.messenger.autorun.plist");
}
} // namespace

bool Platform::setAutorun(const Settings& settings, bool on)
{
    return writeLaunchAgent(getAutorunFile(), getProgram(), settings.getCurrentProfile(), on);
}

void Platform::migrateAutorun(const Settings& settings)
{
    migrateLaunchAgent(getAutorunFile(), getProgram(), settings.getCurrentProfile());
}

bool Platform::migrateLaunchAgent(const QString& file, const QString& program, const QString& profile)
{
    if (profile.isEmpty() || !QFile::exists(file)) {
        return false;
    }
    {
        const QSettings agent(file, QSettings::NativeFormat);
        if (agent.value("Label").toString() != QLatin1String(agentLabel)
            || agent.value("Program").toString() != program || !agent.value("RunAtLoad", false).toBool()
            || agent.value("ProgramArguments").toStringList().contains(QStringLiteral("-p"))) {
            return false;
        }
    }
    return writeLaunchAgent(file, program, profile, true);
}

bool Platform::writeLaunchAgent(const QString& file, const QString& program, const QString& profile, bool on)
{
    QSettings autoRun(file, QSettings::NativeFormat);
    autoRun.setValue("Label", QLatin1String(agentLabel));
    autoRun.setValue("Program", program);
    // KHANDAQ (task 19C, SYS-03): the program alone opened the start window, as no profile was named, where the
    // start with Windows and Linux opens the current profile (-p, appmanager.cpp); now the Mac does the same.
    QStringList arguments{program};
    if (!profile.isEmpty()) {
        arguments << QStringLiteral("-p") << profile;
    }
    autoRun.setValue("ProgramArguments", arguments);
    autoRun.setValue("RunAtLoad", on);
    autoRun.sync();
    return autoRun.status() == QSettings::NoError;
}

bool Platform::getAutorun(const Settings& settings)
{
    std::ignore = settings;
    QSettings autoRun(getAutorunFile(), QSettings::NativeFormat);
    return autoRun.value("RunAtLoad", false).toBool();
}
