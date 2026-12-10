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

#include "src/model/air/airplaybackspeed.h"

#include <QtGlobal>

#include <vector>

/**
 * KHANDAQ (task 29, docs/PLAY-NEXT.md): voice notes and circles that play one after another. When
 * one that the person started plays to the end of its file by itself, the next voice note or circle
 * below in the conversation starts as a tap would start it. The rule of the contract, apart from any
 * widget, against tools/play-next/play_next_vectors.json (test/model/airplaynext_test.cpp); the
 * transcript (ChatWidget) is the chain's owner.
 */
namespace Air {
namespace PlayNext {

/** The longest the chain waits for the bytes of a next one that come by themselves (section 4). */
constexpr qint64 waitMs = 30000;
/** An end reached when less than this was left after a seek by hand is the hand's (section 2). */
constexpr qint64 handSeekTailMs = 400;
/** The speed a circle plays at in a chain, in percent (a circle has no speed in v1). */
constexpr int circleSpeed = PlaybackSpeed::normal;

/** How the one that played stopped (section 2). */
enum class How
{
    /** It reached the end of its file by playing. */
    End,
    Pause,
    Stop,
    Error,
    Call,
    Audio,
    Output,
    Left,
    Background,
    Record,
    Deleted,
    Filtered,
};

/**
 * Whether the next one is looked for (goes_on): only after an End, when the last seek by hand left
 * at least handSeekTailMs to play (seekLeftMs negative: no seek by hand) and the conversation stayed
 * open all the while.
 */
bool goesOn(How how, qint64 seekLeftMs, bool stayedOpen);

/** What a message of the log is, for the chain (section 1): only Voice and Circle are chained. */
enum class Kind
{
    Voice,
    Circle,
    Video,
    Audio,
    Photo,
    File,
    Text,
    Service,
};

/** Where the bytes of a message are (section 1). */
enum class Bytes
{
    /** Whole on this device: ours always, theirs once downloaded. */
    Here,
    /** Theirs, fetched by the client by itself, now or as soon as it can. */
    Coming,
    /** Theirs, waiting for a tap: Download, Accept or Show. */
    Tap,
    /** Theirs, whose download stopped or failed. */
    Stopped,
};

/** A message of the log below the one that ended. */
struct Row
{
    Kind kind = Kind::Text;
    Bytes bytes = Bytes::Here;
    /** A message of a member hidden in a group: the log does not show it. */
    bool hidden = false;
    /** Deleted since. */
    bool deleted = false;
};

/** What a message below does to the chain (section 3). */
enum class Step
{
    /** Passed over: not chained, hidden or deleted. */
    Pass,
    /** Its bytes are here: it plays. */
    Play,
    /** Its bytes are coming: the chain waits for them (section 4). */
    Wait,
    /** It waits for a tap or stopped: the chain ends at it, nothing is fetched. */
    End,
};

/** What the message row does to a chain that reaches it, going down from the one that ended. */
Step stepAt(const Row& row);

/** What follows the one that ended (next_step): the step, and the index of the message it concerns. */
struct Next
{
    Step step = Step::End;
    /** -1 for none. */
    int index = -1;
};

/** next_step over a whole log: ended is the index of the one that ended, -1 when it is gone from it. */
Next nextAfter(const std::vector<Row>& log, int ended);

/** How a wait for a next one ends (after_wait), in ms from the end of the one before. */
struct Waited
{
    bool plays = false;
    qint64 atMs = 0;
};

/**
 * The wait for a next one whose bytes come by themselves: it plays when they are whole within waitMs,
 * unless the download stopped or anything that ends the chain came first (at the same moment, the end
 * wins). Each time negative for one that never came.
 */
Waited afterWait(qint64 wholeAtMs, qint64 stoppedAtMs, qint64 eventAtMs);

/** A stretch of the log, its top and bottom in the log's own units, growing downwards. */
struct Span
{
    Span() = default;
    Span(double top_, double bottom_)
        : top{top_}
        , bottom{bottom_}
    {
    }

    double top = 0;
    double bottom = 0;
};

/**
 * Whether a row is seen: at least half of it, or of the visible part when it is taller, inside the
 * visible part (is_seen, as Air::Resume::isSeen measures it).
 */
bool isSeen(const Span& row, const Span& view);

/** Whether the row stands whole in the visible part, or covers it when it is taller. */
bool isWholeInView(const Span& row, const Span& view);

/** What the log does as the next one starts (section 6). */
struct Follow
{
    bool move = false;
    /** The top of the visible part after the move; meaningful only when it moves. */
    double top = 0;
    bool animate = false;
    /** A voice note plays wherever it stands; a circle only when at least half of it is on screen. */
    bool plays = true;
};

/**
 * The log at the moment the next one starts (follow): it follows only when the one that ended was
 * seen when it ended (endedSeen) and the person is not scrolling it (byHand), moving the least that
 * puts the next one whole in view (its top at the top when it is taller), animated unless the system
 * asks for reduced motion. next is the next one's row at the size it plays at.
 */
Follow follow(const Span& view, bool endedSeen, const Span& next, bool circle, bool byHand,
              bool reduceMotion);

/**
 * The speed a chained one starts at, in percent: a voice note at the voice notes' speed (the one
 * value the app keeps), a circle at circleSpeed.
 */
int speedOf(Kind kind, int voiceSpeed);

} // namespace PlayNext
} // namespace Air
