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

#include "aircamerashot.h"

#include <algorithm>

namespace Air {
namespace CameraShot {

namespace {
QString clock(qint64 ms)
{
    const qint64 seconds = std::max<qint64>(0, ms) / 1000;
    return QStringLiteral("%1:%2").arg(seconds / 60).arg(seconds % 60, 2, 10, QLatin1Char('0'));
}
} // namespace

QSize videoSize(const QSize& camera)
{
    if (camera.width() < 2 || camera.height() < 2) {
        return QSize();
    }
    const bool tall = camera.height() > camera.width();
    const double boxWidth = tall ? boxShort : boxLong;
    const double boxHeight = tall ? boxLong : boxShort;
    const double scale =
        std::min({1.0, boxWidth / camera.width(), boxHeight / camera.height()});
    // Down to even sides: 4:2:0 halves both.
    const int width = std::max(2, static_cast<int>(camera.width() * scale) & ~1);
    const int height = std::max(2, static_cast<int>(camera.height() * scale) & ~1);
    return QSize(width, height);
}

AirCircleEncoder::Format videoFormat(const QSize& camera)
{
    const QSize size = videoSize(camera);
    AirCircleEncoder::Format format;
    format.width = size.width();
    format.height = size.height();
    format.kbps = videoKbps;
    format.maxKbps = videoMaxKbps;
    format.level = 31;
    return format;
}

QString timeText(qint64 elapsedMs)
{
    return clock(std::min(elapsedMs, maxVideoMs)) + QStringLiteral(" / ") + clock(maxVideoMs);
}

// KHANDAQ (task 55): declared with the behaviour the app had: every video as in HD.
QSize videoSize(const QSize& camera, Air::CameraQuality::Choice)
{
    return videoSize(camera);
}

AirCircleEncoder::Format videoFormat(const QSize& camera, Air::CameraQuality::Choice)
{
    return videoFormat(camera);
}

QString timeText(qint64 elapsedMs, qint64)
{
    return timeText(elapsedMs);
}

} // namespace CameraShot
} // namespace Air
