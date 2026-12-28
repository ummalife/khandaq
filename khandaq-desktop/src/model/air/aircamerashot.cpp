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
using Air::CameraQuality::Choice;

QString clock(qint64 ms)
{
    const qint64 seconds = std::max<qint64>(0, ms) / 1000;
    return QStringLiteral("%1:%2").arg(seconds / 60).arg(seconds % 60, 2, 10, QLatin1Char('0'));
}

/** Whether a video in quality of a camera whose pictures are camera is in Full HD. */
bool inFullHd(const QSize& camera, Choice quality)
{
    const int lines = std::min(camera.width(), camera.height());
    return Air::CameraQuality::acting(quality, lines) == Choice::FullHd;
}
} // namespace

QSize videoSize(const QSize& camera, Choice quality)
{
    if (camera.width() < 2 || camera.height() < 2) {
        return QSize();
    }
    const bool fullHd = inFullHd(camera, quality);
    const int boxLong = fullHd ? 1920 : 1280;
    const int boxShort = fullHd ? 1080 : 720;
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

AirCircleEncoder::Format videoFormat(const QSize& camera, Choice quality)
{
    const QSize size = videoSize(camera, quality);
    const bool fullHd = inFullHd(camera, quality);
    AirCircleEncoder::Format format;
    format.width = size.width();
    format.height = size.height();
    format.kbps = fullHd ? 4000 : 2000;
    format.maxKbps = fullHd ? 4800 : 2400;
    format.level = fullHd ? 40 : 31;
    // x264 on one thread codes 1080 lines slower than the camera gives them on a laptop's core.
    format.threads = fullHd ? 4 : 1;
    return format;
}

QString timeText(qint64 elapsedMs, qint64 limitMs)
{
    return clock(std::min(elapsedMs, limitMs)) + QStringLiteral(" / ") + clock(limitMs);
}

} // namespace CameraShot
} // namespace Air
