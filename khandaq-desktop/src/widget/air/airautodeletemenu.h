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

#include <QPoint>
#include <QString>
#include <QStringList>

class QMenu;
class QWidget;

/**
 * KHANDAQ (task 31, docs/AUTO-DELETE.md section 9, rule 2): the choices of auto-delete, as the row
 * of a chat's info and the default of Settings, Privacy open them: the title of the row, Off,
 * 1 hour, 1 day, 1 week, 1 month and Other period, which holds the other periods of section 1, the
 * one held checked; a period held that neither list has stands checked under its name after them.
 * Under them, the notes given (section 11, rule 3). own: the choices of our own timer in a group,
 * titled as its row in the group's settings (`titleOwn`).
 */
namespace AirAutoDeleteMenu {

/** Fills menu; each choice holds its period in seconds as its data (0 for Off). */
void fill(QMenu& menu, qint64 current, const QStringList& notes, bool own = false);

/** Opens the choices at globalPos over parent: the period chosen, or -1 when none was. */
qint64 choose(QWidget* parent, const QPoint& globalPos, qint64 current, const QStringList& notes,
              bool own = false);

} // namespace AirAutoDeleteMenu
