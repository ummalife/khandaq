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

#include <QString>
#include <QtGlobal>

/**
 * KHANDAQ (media speed, 30.11.2026): how fast voice notes and audio files play, apart from any
 * widget. A press on the speed of the note goes 1x, 1.25x, 1.5x, 2x and back to 1x, as on the
 * phones; the choice is the app's, kept for every note after it (Settings::getVoiceSpeed). A speed
 * is counted in percent of the normal one, so that a stored value is a whole number.
 */
namespace Air {
namespace PlaybackSpeed {

/** The normal speed. */
constexpr int normal = 100;

/** The speeds a press goes through, in their order, in percent. */
constexpr int steps[] = {100, 125, 150, 200};

/** The speed after percent; one that is no step goes back to the first. */
int next(int percent);

/** percent when it is a step, else normal: a stored value is read back through it. */
int valid(int percent);

/** The speed as a factor of the normal one: 1.25 for 125. */
double factor(int percent);

/**
 * The speed as a number: "1", "1.25", "1.5", "2". In Latin figures with a dot in every language,
 * as Telegram writes it and as the times of a note are written.
 */
QString number(int percent);

/**
 * The speed as its button says it: "1.25x", the number and a Latin x, as on iOS. The design bans
 * the multiplication sign from the words of the interface (design/check.sh), in every language.
 */
QString label(int percent);

/** How far a note moves in elapsedMs of the clock at percent, in milliseconds. */
qint64 sourceMs(qint64 elapsedMs, int percent);

} // namespace PlaybackSpeed
} // namespace Air
