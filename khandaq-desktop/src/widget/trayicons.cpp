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

#include "trayicons.h"

#include <QImage>
#include <QList>
#include <QPainter>
#include <QPixmap>
#include <QSvgRenderer>

QIcon TrayIcons::icon(const QString& assetSuffix, bool light)
{
    const QString color = light ? QStringLiteral("light") : QStringLiteral("dark");
    const QString path = ":/img/taskbar/" + color + "/taskbar_" + assetSuffix + ".svg";
    const auto known = drawn.constFind(path);
    if (known != drawn.constEnd()) {
        return known.value();
    }

    QSvgRenderer renderer(path);
    QIcon ico;
    const QList<int> trayIconSizes = {16, 20, 24, 32, 48, 64};
    for (const int size : trayIconSizes) {
        QImage image(size, size, QImage::Format_ARGB32_Premultiplied);
        image.fill(Qt::transparent);
        QPainter painter(&image);
        renderer.render(&painter);
        painter.end();
        ico.addPixmap(QPixmap::fromImage(image));
    }
    drawn.insert(path, ico);
    return ico;
}
