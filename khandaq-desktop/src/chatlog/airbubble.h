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

#include "src/model/air/airconversation.h"
#include "src/widget/air/airtokens.h"

#include <QPainterPath>
#include <QRectF>
#include <QSizeF>

class QFont;
class QString;

/**
 * KHANDAQ (01.12.2026, #102): the bubbles of the conversation (design/DESIGN.md, "Bubbles: the
 * conversation on every client") as plain values: the colours of a bubble, the run it stands in
 * with its four radii and the gap over it, how wide it may be, and where its meta stands. The line
 * of the log (ChatLine) draws the answers; nothing here touches the scene or a widget.
 */
namespace AirBubble {

/** What a bubble is filled with. */
enum class Fill
{
    /** Ours. */
    Own,
    /** Anyone else's. */
    Other,
    /** A message that mentions us: the selected ground, the inks of the other side. */
    Mention,
    /** A private message in the group feed, of either side, with the inks of the other side. */
    Private,
};

/** The colours of a bubble, or of a plate that carries the meta. */
struct Inks
{
    /** The fill at rest. */
    AirTokens::Color fill;
    /** The fill while the menu is open, while it is chosen and at the top of the light. */
    AirTokens::Color selected;
    /** What is cut into it: a quote, a glyph, Play, a track. */
    AirTokens::Color plate;
    AirTokens::Color ink;
    /** The second ink, and the checks of a message that went. */
    AirTokens::Color meta;
    AirTokens::Color link;
    /** The marks that say more than "went" (AirMark). */
    AirTokens::Color seen;
    AirTokens::Color transit;
    AirTokens::Color danger;
};

Inks inksOf(Fill fill);
/** Over a picture: the plate of the meta, and of the length of a video. */
Inks mediaInks();
/** On the plate of a day, of a service line and of the meta of a large emoji. */
Inks serviceInks();

/** What stands in the log, as its neighbours see it. */
enum class Stands
{
    /** A message, whatever it carries. */
    Bubble,
    /** A day or the unread mark. */
    Mark,
    /** A line nobody wrote. */
    Service,
};

/** What a run needs to know of one line of the log. */
struct RunEntry
{
    Stands stands = Stands::Bubble;
    Air::RunKey key;
    /** Ours: at the end edge. */
    bool own = false;
    /** A private message, one without a confirmed author and a large emoji: a run of one. */
    bool alone = false;
};

/** The four radii of a bubble, where they stand on the screen. */
struct Corners
{
    Corners() = default;
    Corners(qreal atTopLeft, qreal atTopRight, qreal atBottomRight, qreal atBottomLeft);

    qreal topLeft = 0;
    qreal topRight = 0;
    qreal bottomRight = 0;
    qreal bottomLeft = 0;

    bool operator==(const Corners& other) const;
    bool operator!=(const Corners& other) const;
};

/** Where a line of the log stands in its run. */
struct Place
{
    /** A bubble of its run stands right above it, right below it. */
    bool joinsAbove = false;
    bool joinsBelow = false;
    /** The four radii, for a bubble at least twice as tall (fitted). */
    Corners corners;
    /** The gap to the line above it, whatever that is. */
    int gapAbove = 0;
};

/**
 * Where entry stands, with above and below its neighbours in the log, marks and service lines
 * included, null at an end of the log. A run is messages one after another with the same author and
 * side, on the same day, each less than five minutes after the one before, with nothing between
 * them. The corners on the author's side that face a bubble of the run are 6, the others are 16.
 */
Place placeOf(const RunEntry& entry, const RunEntry* above, const RunEntry* below,
              bool rightToLeft);

/** The gap between two lines of the log one under another; oneRun: they are of one run. */
int gapBetween(Stands above, Stands below, bool oneRun);

/** The four radii the same. */
Corners sameCorners(qreal radius);
/** The radii of a box of size: none is more than half of its smaller side. */
Corners fitted(const Corners& corners, const QSizeF& size);
/** The outline of a box with those corners. */
QPainterPath pathOf(const QRectF& box, const Corners& corners);

/** The column of a log width wide: the whole of it, at any width (inbox #138). */
struct Column
{
    qreal start = 0;
    qreal width = 0;
};

Column columnOf(qreal logWidth);

/** The message font against the standard one, the measure of what follows the message size. */
qreal scaleOf(const QFont& message, const QFont& standard);

/**
 * The widest bubble: the smaller of 0.8 of the column, rounded down, and 520 in proportion with the
 * message size, the tile beside it not counted; never past the margins of the column, nor, for one
 * with a tile beside it, past what the tile leaves between them.
 */
qreal widestOf(qreal column, qreal scale, qreal tile);
/** The room of the tile of a group: the tile and 8 after it. */
qreal tileRoom();

/** How wide the inside of a bubble is, and whether its meta ends the last line of its text. */
struct Fit
{
    qreal inner = 0;
    bool metaShares = false;
};

/**
 * A text natural wide with its last line lastLine wide, both as they lie at most innerMost wide,
 * and a meta of metaWidth: the meta ends the last line when that leaves 8 and the meta free within
 * innerMost, and the inside grows for it; else it takes a line of its own. runsWithInterface: the
 * last paragraph; one that runs against it ends at the far edge, so its meta takes the next line.
 */
Fit fitText(qreal natural, qreal lastLine, bool runsWithInterface, qreal metaWidth,
            qreal innerMost);

/**
 * A body that is not words, natural wide: the meta stands beside it when it leaves 8 and the meta
 * free, else on a line of its own. A body never runs under the meta.
 */
Fit fitBody(qreal natural, qreal metaWidth, qreal innerMost);

/**
 * How many emoji a text is, when it is one to three emoji (grapheme clusters, each an emoji) and
 * nothing else, white space around it aside; 0 for any other text.
 */
int largeEmojiCount(const QString& words);

/**
 * How much lower than its place a message starts that arrives: theirs 8; ours, which comes out of
 * the field, by its own height and the gap to the field, at most 64.
 */
qreal riseOf(bool own, qreal height, qreal gapToField);
/**
 * How much lower than theirs the lines over it start, which move up with ours: by what the log
 * scrolled for it, at most as much as it rises, so it never runs over them.
 */
qreal logRiseOf(bool own, qreal scrolled, qreal rise);

} // namespace AirBubble
