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

#include <QHash>
#include <QIcon>
#include <QString>

/**
 * KHANDAQ (power, 01.12.2026): the icons of the tray (img/taskbar), each drawn once. The mark of
 * something new blinks every second until the window is looked at, and each blink drew the icon
 * anew from its SVG in six sizes.
 */
class TrayIcons
{
public:
    /**
     * @param assetSuffix the status, with _event for the mark (Status::getAssetSuffix)
     * @param light for a dark tray (Settings::getLightTrayIcon)
     */
    QIcon icon(const QString& assetSuffix, bool light);

private:
    QHash<QString, QIcon> drawn;
};
