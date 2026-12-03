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

#include <QNetworkProxy>
#include <QString>

/** KHANDAQ (0.2.66): what the update check reads and keeps (General, UpdateHighestSeen and, since
 * task 15, Update in khandaq.ini). */
class IUpdateSettings
{
public:
    IUpdateSettings() = default;
    virtual ~IUpdateSettings();
    IUpdateSettings(const IUpdateSettings&) = default;
    IUpdateSettings& operator=(const IUpdateSettings&) = default;
    IUpdateSettings(IUpdateSettings&&) = default;
    IUpdateSettings& operator=(IUpdateSettings&&) = default;

    /** The switch in About: whether Khandaq checks by itself. */
    virtual bool getCheckUpdates() const = 0;
    /** The proxy of the profile, which every request of the update goes through. */
    virtual QNetworkProxy getProxy() const = 0;
    /** When a check last went through, in seconds since the epoch; 0 for never. */
    virtual qint64 getUpdateLastCheck() const = 0;
    virtual void setUpdateLastCheck(qint64 secondsSinceEpoch) = 0;
    /** The highest version a verified manifest has shown for platform, a key of the manifest
     * ("0.2.65"); empty for none. Copies of more than one kind can share these settings, a .deb and
     * a portable folder on one Linux, and the platforms of a manifest need not carry one version. */
    virtual QString getUpdateHighestSeen(const QString& platform) const = 0;
    virtual void setUpdateHighestSeen(const QString& platform, const QString& version) = 0;
    /** The highest serial of a verified manifest; 0 for none. */
    virtual qint64 getUpdateManifestSerial() const = 0;
    virtual void setUpdateManifestSerial(qint64 serial) = 0;
    /**
     * KHANDAQ (task 15): what the update of every platform keeps (khandaq-update.json, the group
     * Update of khandaq.ini), by a key UpdateCheck names: the serial and the time of the last
     * verified manifest, the install's random seed, and per channel the highest version seen and
     * Later. Apart from the profiles, so that none of it ever touches them. Empty for none.
     */
    virtual QString getUpdateState(const QString& key) const = 0;
    virtual void setUpdateState(const QString& key, const QString& value) = 0;
    /** Writes the settings to disk. */
    virtual void saveGlobal() = 0;
};
