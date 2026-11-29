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

#include "airvoiceseek.h"

#include <qnamespace.h>

#include <cmath>

namespace Air {
namespace VoiceSeek {

namespace {

/** share within 0 to 1; 0 for what is no number. */
double clampedShare(double share)
{
    return std::isfinite(share) ? qBound(0.0, share, 1.0) : 0.0;
}

} // namespace

double shareAt(qreal x, qreal width, qreal inset, bool rightToLeft)
{
    const qreal track = width - 2 * inset;
    if (!(track > 0)) {
        return 0.0;
    }
    const qreal fromStart = rightToLeft ? width - inset - x : x - inset;
    return clampedShare(fromStart / track);
}

qreal knobX(double share, qreal width, qreal inset, bool rightToLeft)
{
    const qreal track = qMax<qreal>(0, width - 2 * inset);
    const qreal fromStart = clampedShare(share) * track;
    return rightToLeft ? width - inset - fromStart : inset + fromStart;
}

qint64 positionAt(double share, qint64 lengthMs)
{
    if (lengthMs <= 0) {
        return 0;
    }
    return static_cast<qint64>(std::llround(clampedShare(share) * static_cast<double>(lengthMs)));
}

double shareOf(qint64 positionMs, qint64 lengthMs)
{
    if (lengthMs <= 0) {
        return 0.0;
    }
    return clampedShare(static_cast<double>(positionMs) / static_cast<double>(lengthMs));
}

qint64 stepped(qint64 positionMs, int steps, qint64 lengthMs)
{
    // Past the end first, then before the start: a length not known (0 or less) gives 0.
    return qMax<qint64>(0, qMin(lengthMs, positionMs + steps * stepMs));
}

int arrowSteps(int key, bool rightToLeft)
{
    switch (key) {
    case Qt::Key_Right:
        return rightToLeft ? -1 : 1;
    case Qt::Key_Left:
        return rightToLeft ? 1 : -1;
    default:
        return 0;
    }
}

} // namespace VoiceSeek
} // namespace Air
