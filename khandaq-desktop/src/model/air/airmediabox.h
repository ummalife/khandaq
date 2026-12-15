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

#include <QRect>
#include <QSize>

/**
 * KHANDAQ (inbox #170 and #177, docs/MEDIA-BOX.md): the box of a photo or a video alone in its
 * bubble, the same on every client: 300 wide in the shape of the picture held between 3:4 and
 * 16:9, the middle of a picture beyond them, a caption as wide as the box between the paddings.
 * Its numbers are in pixels at the scale of the interface; tools/media-box holds the vectors.
 */
namespace Air {
namespace MediaBox {

/** Section 2: the box at most this wide and this high. */
constexpr int widest = 300;
constexpr int highest = 400;

/**
 * Sections 2 and 3: the box of a picture of that shape, upright (its size, or any multiple of
 * it); invalid for no shape. A picture smaller than the box takes the box all the same.
 */
QSize box(const QSize& shape);

/** Section 2, rule 4: the box in a bubble at most room wide, taken down in proportion. */
QSize within(const QSize& box, int room);

/**
 * Section 3: the part of a picture of that size, upright, its box shows, in its pixels: all of
 * it between 3:4 and 16:9, else its middle at the nearer of the two; null for no picture.
 */
QRect cut(const QSize& picture);

} // namespace MediaBox
} // namespace Air
