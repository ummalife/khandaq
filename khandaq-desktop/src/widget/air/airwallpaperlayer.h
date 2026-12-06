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

#include "src/model/air/airwallpaper.h"

#include <QImage>
#include <QRect>
#include <QRgb>
#include <QSize>
#include <QVector>

class QPainter;

/**
 * KHANDAQ (task 16, stage 3): a chat wallpaper drawn (design/DESIGN.md, "Chat backgrounds", "How it
 * is drawn"), under the log and never moving with it: the ground, a pattern's tile drawn once at
 * full opacity and repeated at the ink's alpha, the soft patterns and the gradients drawn once per
 * size of their area. Never mirrored: the area's top left corner is where the first tile starts, in
 * either direction.
 */
namespace AirWallpaper {

/**
 * What a wallpaper shows on a palette, found once per choice and palette, never per draw: its entry
 * and its colours. A photo whose file is gone is given as none (Air::Photo::drawn).
 */
struct Look
{
    Air::Wallpaper::Entry entry;
    /** The ground: chat-ground moved by the brightness, or a solid colour. */
    QRgb ground = 0;
    /** The second stop of a gradient. */
    QRgb stop = 0;
    /** The pattern's ink (ink-3) and the colours aurora fades from (bubble-own, mark-seen), opaque. */
    QRgb ink = 0;
    QRgb own = 0;
    QRgb seen = 0;
    /** The ink's alpha at the intensity. */
    double alpha = 0.0;
    /**
     * KHANDAQ (task 16, stage 3, part 3): a photo's picture, laid aspect-filled and centred over the area (the
     * screen's blurred preview, or a conversation's cut of its stored file); while there is none, the ground.
     */
    QImage picture;
    /** chat-ground at the alpha of the photo's dim on the side drawn, laid over the picture. */
    QRgb veil = 0;

    /** One colour over the whole area: none, a solid colour, or a gradient whose stops are one (the black side). */
    bool plain() const;
    bool operator==(const Look& other) const;
    bool operator!=(const Look& other) const;
};

/**
 * The look of entry over palette; dark says the palette is of the night side (dark or black), whose colour a solid
 * colour of its own shows.
 */
Look lookOf(const Air::Wallpaper::Entry& entry, const Air::Derive::Palette& palette, bool dark);
/** Every colour role as AirStyle draws it now. */
Air::Derive::Palette paletteInForce();

/**
 * The tiles of the patterns, each drawn once at the screen's scale: one bitmap per pattern, scale, screen scale and
 * ink, the current and the previous kept, no more (design/DESIGN.md, "Performance").
 */
class Tiles
{
public:
    static Tiles& shared();
    /** The tile of a pattern drawn in ink at full opacity, its device pixels at a ratio of 1. */
    QImage tile(Air::Wallpaper::Pattern pattern, double scale, qreal devicePixelRatio, QRgb ink);
    /** How many tiles were drawn since the start or clear(). */
    int made() const;
    int kept() const;
    void clear();

private:
    struct Kept
    {
        Air::Wallpaper::Pattern pattern;
        double scale;
        qreal ratio;
        QRgb ink;
        QImage image;
    };
    QVector<Kept> tiles;
    int drawn = 0;
};

/**
 * The soft patterns and the gradients of an area, drawn once per size into a picture of at most 1
 * MB that is stretched over it; the current and the previous kept.
 */
class Layers
{
public:
    static Layers& shared();
    QImage layer(const Look& look, const QSize& area, qreal devicePixelRatio);
    int made() const;
    int kept() const;
    void clear();

private:
    struct Kept
    {
        Look look;
        QSize area;
        qreal ratio;
        QImage image;
    };
    QVector<Kept> layers;
    int drawn = 0;
};

/** The tile of a pattern: strokes and dots in ink at full opacity, the neighbours' that reach into it included. */
QImage drawTile(Air::Wallpaper::Pattern pattern, double scale, qreal devicePixelRatio, QRgb ink);

/**
 * Paints the part target of the wallpaper whose area is area, both in the painter's coordinates;
 * devicePixelRatio is that of the device painted.
 */
void paint(QPainter& painter, const QRect& target, const QRect& area, const Look& look,
           qreal devicePixelRatio);

} // namespace AirWallpaper
