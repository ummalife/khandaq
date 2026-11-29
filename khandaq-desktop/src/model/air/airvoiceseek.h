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

#include <QtGlobal>

/**
 * KHANDAQ (voice knob, 29.11.2026): where the knob on the wave of a voice note stands, and where
 * the pointer and the arrows move it, apart from any widget (AirVoiceWave). The track of the knob
 * keeps an inset off each edge of the wave, so the knob is never cut, and runs from the start edge
 * of the interface: the right one in Arabic. A share is how much of the note lies before a point,
 * 0 to 1.
 */
namespace Air {
namespace VoiceSeek {

/** The knob across, in px: at rest, and while the pointer drags it. */
constexpr int knobPx = 12;
constexpr int heldKnobPx = 18;

/** How far a press of an arrow moves the note. */
constexpr qint64 stepMs = 5000;

/**
 * The share at x on a wave width px wide whose track keeps inset px off each edge: 0 before the
 * track, 1 past it, and 0 on a wave too narrow for a track.
 */
double shareAt(qreal x, qreal width, qreal inset, bool rightToLeft);

/** Where the centre of the knob stands for share on that wave: shareAt the other way round. */
qreal knobX(double share, qreal width, qreal inset, bool rightToLeft);

/** The time at share of a note lengthMs long, within the note; 0 while its length is not known. */
qint64 positionAt(double share, qint64 lengthMs);

/** The share positionMs is of a note lengthMs long, 0 to 1; 0 while its length is not known. */
double shareOf(qint64 positionMs, qint64 lengthMs);

/**
 * positionMs moved by steps of stepMs, later for a positive count, earlier for a negative one, and
 * never past either end of the note; 0 while its length is not known.
 */
qint64 stepped(qint64 positionMs, int steps, qint64 lengthMs);

/**
 * The steps a press of key moves the note: 1 later, -1 earlier, 0 for a key other than Left and
 * Right. In right-to-left the note runs leftwards, so Left moves it on, as a slider does there.
 */
int arrowSteps(int key, bool rightToLeft);

} // namespace VoiceSeek
} // namespace Air
