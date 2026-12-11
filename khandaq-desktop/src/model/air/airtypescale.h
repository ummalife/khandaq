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

/**
 * KHANDAQ (task 16, stage 4): the person's text settings (design/DESIGN.md, "Font settings"), the rules of
 * derive.TypeScale in tools/appearance/derive.py on the constants of AirTokens::TypeScale, tested against the
 * vectors every client reads ("type" in tools/appearance/theme_vectors.json).
 */
namespace Air {
namespace TypeScale {

enum class Kind
{
    Message,
    Interface,
    /**
     * KHANDAQ (K5, X-2): the interface size of the desktop, the steps of Interface between its own ends (tokens.json
     * type-scale.interface.desktop-min and desktop-max, 100 to 200 %): a computer has no text size of the system to
     * make words larger, and Qt 5 draws a window broken at a scale factor below 1.
     */
    DesktopInterface
};

enum class Spacing
{
    Compact,
    Normal,
    Relaxed
};

/** The five presets, XS to XL: a preset by its index, 0 to 4; 2 is M. */
constexpr int presetCount = 5;
double preset(int index);

/**
 * The factor of a number of the fine slider: kept in the range of its kind and taken to the nearest of the presets
 * and the slider's steps; at an equal distance a preset, otherwise the larger.
 */
double size(double value, Kind kind);

/** The preset a factor is, or -1 when it is a size of the fine slider only. */
int presetOf(double factor);

/**
 * Message text in pixels: its role at M times the size times the system's scale, never above the clamp, unless the
 * system's scale alone draws the role larger: then never above that.
 */
double messagePx(double basePx, double factor, double systemScale);

/** Whether the accessibility layout of a conversation takes over. */
bool accessibilityLayout(double factor, double systemScale);

/**
 * A role of the interface: its default times the size times the system scale, at most twice its default, unless the
 * system's scale alone draws it larger: then never above that.
 */
double rolePx(double defaultPx, double factor, double systemScale);

/** The line of a role drawn at px: grown with its size and with the spacing in proportion to Normal. */
double linePx(double defaultLine, double defaultPx, double px, Spacing spacing);

/**
 * The line spacing as a multiple of the line a face draws by itself at its size, which is Normal: the line of any
 * role grows in proportion to the chosen ratio over Normal (design/DESIGN.md, "Lines").
 */
double lineMultiple(Spacing spacing);

/** A Qt weight with Heavier on; one not in the table stays. */
int heavier(int weight);

/** The message size nearest to a font of px pixels chosen in the old dialog, basePx at M. */
double fromPixelSize(double px, double basePx);

} // namespace TypeScale
} // namespace Air
