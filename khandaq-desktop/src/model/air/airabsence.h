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

#include <QVector>
#include <QtGlobal>

namespace Air {

/** How long before the note of the leaving an entry that came after it may be dated. */
constexpr qint64 absenceSlackMs = 2000;
/** How long after the return a client that was cut off gets what it missed. */
constexpr qint64 absenceCatchUpMs = 30000;

/** KHANDAQ (01.12.2026, inbox #104): an entry of a log, as absenceLineOf weighs it. */
struct AbsenceEntry
{
    /** Its index in the log, which grows as entries come, wherever they stand. */
    qint64 arrival = 0;
    /** The date unread entries are counted by: the receipt, or the time of a row relayed. */
    qint64 dateMs = 0;
    /** Whether it counts as unread: shown, and of someone else. */
    bool counts = false;
    /** The entry it counts as: itself, or its album. */
    qint64 entry = 0;
};

/** How a log stood as its window went off the screen, and how it is back. */
struct Absence
{
    /** The index the next entry to come gets. */
    qint64 nextArrival = 0;
    qint64 leftMs = 0;
    /** Whether the view stood at the end of the log. */
    bool atEnd = false;
    qint64 backMs = 0;
    /** Whether what was missed may still come: the client was cut off as the window was back. */
    bool catchesUp = false;
    /** Whether the person was at work in the chat since the window was back. */
    bool touched = false;
};

/** Where "Unread messages" goes, the window back on the screen. */
struct AbsenceLine
{
    /** The entries that came; with none the line and the view stay as they are. */
    int count = 0;
    /** The entry it stands over, with any. */
    qint64 entry = -1;
    /** Whether the view goes to the line. */
    bool moves = false;
};

/**
 * KHANDAQ (01.12.2026, inbox #104): the chat in front is back after its window was off the screen:
 * "Unread messages" stands over the first, as the transcript shows them, of the entries that came
 * meanwhile, count as unread and are not dated before the leaving. One dated before it, which a
 * group relays from its history, stands at its own time and carries no line. The view goes there
 * when it stood at the end; of a person who reads further up it stays. Told at the return, and as
 * an entry comes while the absence goes on (absenceGoesOn). The rule of every client
 * (design/DESIGN.md, "Unread messages."), with its cases in tools/absence/absence_vectors.json.
 * @param shown Entries of the log in the order the transcript shows them; those from before the
 * leaving may be among them
 */
AbsenceLine absenceLineOf(const QVector<AbsenceEntry>& shown, const Absence& absence, qint64 nowMs);

/**
 * Whether what comes at nowMs, after the return, is still of the absence: a client that was cut off
 * gets what it missed then, for a while and until the person is at work in the chat.
 */
bool absenceGoesOn(const Absence& absence, qint64 nowMs);

} // namespace Air
