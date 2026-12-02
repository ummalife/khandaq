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

#include "airabsence.h"

#include <QSet>

namespace Air {

AbsenceLine absenceLineOf(const QVector<AbsenceEntry>& shown, const Absence& absence, qint64 nowMs)
{
    AbsenceLine line;
    if (nowMs != absence.backMs && !absenceGoesOn(absence, nowMs)) {
        return line;
    }
    QSet<qint64> counted;
    for (const AbsenceEntry& came : shown) {
        if (came.arrival < absence.nextArrival || !came.counts
            || came.dateMs < absence.leftMs - absenceSlackMs) {
            continue;
        }
        if (counted.isEmpty()) {
            line.entry = came.entry;
        }
        counted.insert(came.entry);
    }
    line.count = counted.size();
    line.moves = absence.atEnd && line.count > 0;
    return line;
}

bool absenceGoesOn(const Absence& absence, qint64 nowMs)
{
    return absence.catchesUp && !absence.touched && nowMs >= absence.backMs
           && nowMs - absence.backMs <= absenceCatchUpMs;
}

} // namespace Air
