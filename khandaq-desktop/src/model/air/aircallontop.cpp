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

#include "aircallontop.h"

#include <QtGlobal>

#include <cmath>

namespace Air {
namespace CallOnTop {

namespace {
constexpr int audioWidth = 280;
constexpr int audioHeight = 64;
constexpr int videoLongSide = 320;
constexpr int videoShortSide = 180;
constexpr int gap = 16;
} // namespace

bool shows(const Scene& scene)
{
    const bool callOn = scene.call == Call::On || scene.call == Call::Ours;
    const bool inFront = scene.active && scene.windowShown;
    return callOn && !inFront && !scene.locked && scene.enabled && scene.canStayOnTop;
}

bool canStayOnTop(const QString& platformName)
{
    return !platformName.startsWith(QLatin1String("wayland"));
}

QSize audioSize()
{
    return QSize(audioWidth, audioHeight);
}

QSize videoSize(const QSize& picture)
{
    if (picture.width() <= 0 || picture.height() <= 0) {
        return QSize(videoLongSide, videoShortSide);
    }
    const bool landscape = picture.width() >= picture.height();
    const double longer = landscape ? picture.width() : picture.height();
    const double shorter = landscape ? picture.height() : picture.width();
    const int side =
        qBound(videoShortSide, static_cast<int>(std::lround(videoLongSide * shorter / longer)),
               videoLongSide);
    return landscape ? QSize(videoLongSide, side) : QSize(side, videoLongSide);
}

int edgeGap()
{
    return gap;
}

QPoint firstPlace(const QRect& workArea, const QSize& size, bool rightToLeft)
{
    const int x = rightToLeft ? workArea.left() + gap : workArea.right() + 1 - gap - size.width();
    return keptInside(workArea, size, QPoint(x, workArea.top() + gap));
}

QPoint keptInside(const QRect& workArea, const QSize& size, const QPoint& at)
{
    const int x = qMax(workArea.left(), qMin(at.x(), workArea.right() + 1 - size.width()));
    const int y = qMax(workArea.top(), qMin(at.y(), workArea.bottom() + 1 - size.height()));
    return QPoint(x, y);
}

QString screenKey(const QString& name, const QSize& size)
{
    return QStringLiteral("%1 %2x%3").arg(name).arg(size.width()).arg(size.height());
}

} // namespace CallOnTop
} // namespace Air
