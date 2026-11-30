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

#include "airplaybackspeed.h"

namespace Air {
namespace PlaybackSpeed {

int next(int percent)
{
    const int count = static_cast<int>(sizeof(steps) / sizeof(steps[0]));
    for (int index = 0; index < count; ++index) {
        if (steps[index] == percent) {
            return steps[(index + 1) % count];
        }
    }
    return steps[0];
}

int valid(int percent)
{
    for (const int step : steps) {
        if (step == percent) {
            return percent;
        }
    }
    return normal;
}

double factor(int percent)
{
    return static_cast<double>(valid(percent)) / normal;
}

QString number(int percent)
{
    const int value = valid(percent);
    const int whole = value / normal;
    const int hundredths = value % normal;
    if (hundredths == 0) {
        return QString::number(whole);
    }
    // 1.5 rather than 1.50.
    QString fraction = QString::number(hundredths).rightJustified(2, QLatin1Char('0'));
    while (fraction.endsWith(QLatin1Char('0'))) {
        fraction.chop(1);
    }
    return QStringLiteral("%1.%2").arg(whole).arg(fraction);
}

QString label(int percent)
{
    return number(percent) + QLatin1Char('x');
}

qint64 sourceMs(qint64 elapsedMs, int percent)
{
    return elapsedMs * valid(percent) / normal;
}

} // namespace PlaybackSpeed
} // namespace Air
