/*
    Copyright © 2020 by The qTox Project Contributors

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

#include "src/model/air/airnotifylevel.h"

#include <QStringList>

class INotificationSettings
{
public:
    INotificationSettings() = default;
    virtual ~INotificationSettings();
    INotificationSettings(const INotificationSettings&) = default;
    INotificationSettings& operator=(const INotificationSettings&) = default;
    INotificationSettings(INotificationSettings&&) = default;
    INotificationSettings& operator=(INotificationSettings&&) = default;

    virtual bool getNotify() const = 0;
    virtual void setNotify(bool newValue) = 0;

    virtual bool getShowWindow() const = 0;
    virtual void setShowWindow(bool newValue) = 0;

    virtual bool getDesktopNotify() const = 0;
    virtual void setDesktopNotify(bool enabled) = 0;

    virtual bool getNotifySound() const = 0;
    virtual void setNotifySound(bool newValue) = 0;

    /**
     * KHANDAQ (task 18, D6; docs/DESIGN-spaces.md 9.2): what this profile's notifications show, in the system and in
     * the band of the window. Off shows none, with Notify about new messages on too.
     */
    virtual Air::Notify::Level getNotifyLevel() const = 0;
    /** Picking a level, the same one too, ends getNotifyNameless. */
    virtual void setNotifyLevel(Air::Notify::Level level) = 0;
    /**
     * Moved over from Hide message text, which kept the name out of the system notification and in the band: the
     * system notification stays without the name until the person picks a level, so that nobody sees more than
     * before.
     */
    virtual bool getNotifyNameless() const = 0;

    virtual bool getBusySound() const = 0;
    virtual void setBusySound(bool newValue) = 0;

    /**
     * Settings > Notifications, Only when someone mentions you (GRP-08), the other way round: true
     * while the switch is off. KHANDAQ (10.12.2026): kept with each profile, as on the phones.
     */
    virtual bool getGroupAlwaysNotify() const = 0;
    virtual void setGroupAlwaysNotify(bool newValue) = 0;
};
