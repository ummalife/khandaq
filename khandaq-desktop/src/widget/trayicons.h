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

class QVariant;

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

    /**
     * KHANDAQ (inbox #138, 04.12.2026): whether the light icon goes. On Windows the one for its
     * taskbar, light or dark as the person set it in Windows (lookAtTaskbar): the dark icon
     * vanished on a dark taskbar, the default of Windows 10, in the tray and on the window's
     * button. Elsewhere the one the settings chose, as the system does not tell of its panel.
     */
    bool light(bool chosen) const;
    /** Windows: looks again whether its taskbar is dark; true when it changed. Elsewhere false. */
    bool lookAtTaskbar();
    /**
     * Whether the taskbar of Windows is dark by SystemUsesLightTheme (HKCU, Themes\Personalize):
     * 0 dark, 1 light, and dark without one, as before Windows 10 1903 the taskbar is dark.
     */
    static bool taskbarDarkFrom(const QVariant& systemUsesLightTheme);

private:
    QHash<QString, QIcon> drawn;
#ifdef Q_OS_WIN
    // Read on Windows only (light, lookAtTaskbar): elsewhere the system does not tell of its panel.
    bool taskbarDark = true;
#endif
};
