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
#include <qnamespace.h>

#include <cstddef>
#include <cstdint>

/**
 * KHANDAQ (MED-04, 10.12.2026): the video viewer of the desktop, apart from any widget: where a
 * start goes on from, what letting go of the bar does to the playback, how loud the sound is, and
 * what a key does. The phones' rules of their video bars (MediaSeek on Android and iOS), ported:
 * the knob, its track and the 5 s step of the arrows are the voice notes' own (Air::VoiceSeek).
 */
namespace Air {
namespace VideoPlayback {

/**
 * A video at rest this close to its end counts as played out: a start goes from the beginning
 * (MediaSeek.AT_END_MS of the phones), so the knob does not stay at the end when Play is pressed.
 */
constexpr qint64 atEndMs = 400;

/** The volume, in percent of the sound of the file: all of it, and a press of a key. */
constexpr int fullVolume = 100;
constexpr int volumeStep = 10;

/** How long the controls stay over a video that plays while the pointer and the keys rest. */
constexpr int controlsRestMs = 3000;

/** Whether a video at rest at positionMs of lengthMs counts as played out (atEndMs). */
bool atEnd(qint64 positionMs, qint64 lengthMs);

/**
 * Where a start goes on from: the place it was paused or put at, held within the length; from the
 * beginning when there is none, or the place counts as played out. A length not known yet keeps
 * the place as it is.
 */
qint64 startAt(qint64 savedMs, qint64 lengthMs);

/**
 * Whether letting go of a dragged bar starts the playback again: when it played as the bar was
 * taken and has stopped since (it came to its end meanwhile). One that plays goes on by itself; one
 * that was paused stays paused where the bar was let go.
 */
bool resumes(bool playingWhenTaken, bool playingNow);

/** percent moved by steps of volumeStep, louder for a positive count, within 0 and fullVolume. */
int volumeStepped(int percent, int steps);

/**
 * What the samples are multiplied by at a volume of percent: 0 muted or at 0, 1 at fullVolume, and
 * the square of the share between, as the ear hears a step about the same anywhere on the slider.
 */
double gainOf(int percent, bool muted);

/** Each of count samples multiplied by gain (0 to 1), rounded; gain 1 leaves them as they are. */
void applyGain(int16_t* samples, size_t count, double gain);

/** What a key does in the viewer while it shows a video. */
enum class Key
{
    None,
    Close,
    PlayPause,
    /** 5 s earlier or later, as the arrows move a voice note (Air::VoiceSeek::stepMs). */
    Earlier,
    Later,
    Louder,
    Quieter,
    Mute,
    /** The item before or after in an album. */
    PreviousItem,
    NextItem,
};

/**
 * The action of key with modifiers: Esc closes; Space and the media key play and pause; Left and
 * Right move the video by 5 s, as the language reads (Right is earlier in right-to-left); Up and
 * Down change the volume; M mutes; Page Up and Page Down page through an album. A key with Ctrl,
 * Alt or Meta, or Shift, does nothing here: it stays the system's or the window's.
 */
Key keyOf(int key, Qt::KeyboardModifiers modifiers, bool rightToLeft);

} // namespace VideoPlayback
} // namespace Air
