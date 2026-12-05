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

#include "src/widget/air/airtokens.h"

#include <QMap>
#include <QRgb>
#include <QString>
#include <QVector>

#include <array>

/**
 * KHANDAQ (task 16, stage 2b, part 3): a palette from a few seeds on the device (design/DESIGN.md,
 * "Themes on tokens" and "Your colours"), the port of tools/appearance/derive.py on the constants
 * gen-design-tokens.py writes into AirTokens::Derive, tested against the vectors every client reads
 * (tools/appearance/theme_vectors.json: "oklch", "gamut", "contrast", "auto_ink", "authored",
 * "custom", "swatches").
 *
 * Colours are #AARRGGBB; the colour math is Björn Ottosson's OKLab of sRGB (D65), contrast is
 * WCAG 2.x. The steps keep the order of the reference's, so a colour derived here is the
 * reference's within one step of a channel.
 */
namespace Air {
namespace Derive {

using Code = AirTokens::Derive::Warning;
using Seed = AirTokens::Derive::Seed;
using Side = AirTokens::Side;

/** Every colour role of a palette, by AirTokens::Color. */
using Palette = std::array<QRgb, AirTokens::colorCount>;
/** A person's colours by seed (AirTokens::Derive::Seed), 0 where none is chosen. */
using Colours = std::array<QRgb, AirTokens::Derive::seedCount>;

struct Lab
{
    double l;
    double a;
    double b;
};

struct Lch
{
    double l;
    double c;
    /** In degrees, 0 to 360. */
    double h;
};

/** OKLab of an sRGB colour; the alpha is left out. */
Lab toOklab(QRgb colour);
Lch toOklch(QRgb colour);
/**
 * OKLCH to an opaque sRGB colour. Out of the gamut the chroma halves its way in (24 steps): the hue
 * and the lightness are kept, which is what a person chose.
 */
QRgb fromOklch(double lightness, double chroma, double hue);

/** WCAG 2.x relative luminance, with the 0.03928 threshold of build.py. */
double luminance(QRgb colour);
double contrast(QRgb fg, QRgb bg);
/** top over bottom by top's alpha; opaque. */
QRgb composite(QRgb top, QRgb bottom);
/** A translucent ground is judged over black and over white, a translucent ink over its ground. */
double worstContrast(QRgb fg, QRgb bg);
/** How far two colours stand apart for the eye: their OKLab distance. */
double distance(QRgb a, QRgb b);
/** How far apart in colour alone: the a, b plane of OKLab, lightness left out. */
double hueDistance(QRgb a, QRgb b);
/** The ink that stands further from the fill, the dark one when both stand as far. */
QRgb autoInk(QRgb fill, QRgb darkInk, QRgb lightInk);

/** A ground and the contrast a colour must hold on it. */
struct Demand
{
    QRgb ground;
    double min;
};

/**
 * Moves fg in lightness only, the least, in steps of step, until it holds every demand: darker on
 * grounds whose mean luminance is above 0.18, else lighter. ok, when given, says whether it found
 * one; if not, the extreme reached.
 */
QRgb fit(QRgb fg, const QVector<Demand>& demands, double step, bool* ok = nullptr);

/** The seeds of a side: the neutral tint when tinted, and the colours, 0 where none is set. */
struct Seeds
{
    bool tinted = false;
    double hue = 0.0;
    double chroma = 0.0;
    Colours colours = Colours();
};

/** The seeds of an authored theme on the light side, or on the dark one for dark and black. */
Seeds themeSeeds(AirTokens::Theme theme, Side side);

/** A contrast rule that does not hold: fg on ground at ratio, below min. */
struct Failure
{
    AirTokens::Color fg;
    AirTokens::Color ground;
    double ratio;
    double min;
};

/**
 * The palette of one side (light, dark or black) from the Air palette and seeds, every fitted colour fitted to its
 * rules (derive.Model.derive_palette); failures, when given, gets every contrast rule that still does not hold.
 */
Palette derivePalette(const Seeds& seeds, Side side, QVector<Failure>* failures = nullptr);

/** A separation rule that does not hold: fill closer than min to other. */
struct SeparationFailure
{
    Code code;
    AirTokens::Color fill;
    AirTokens::Color other;
    double gap;
    double min;
};
QVector<SeparationFailure> separationFailures(const Palette& palette);

/**
 * A warning of a person's colour (design/DESIGN.md, "A person's own colours"): its code, the
 * person's colour that causes it, the colour that fails and what it fails against (none for
 * unreadable and hard-to-read), the value and its minimum, and the fix: the nearest colour of that
 * seed that clears every warning it causes, if there is one.
 */
struct Warning
{
    Code code;
    Seed seed;
    AirTokens::Color token;
    bool hasAgainst = false;
    AirTokens::Color against = AirTokens::Color();
    double value = 0.0;
    double min = 0.0;
    bool hasFix = false;
    QRgb fix = 0;
};

struct Custom
{
    Palette palette;
    /** In the order of the reference: one per seed and code. */
    QVector<Warning> warnings;
};

/**
 * A person's colours of one side over an authored theme (derive.Model.custom_palette): the theme's
 * seeds with theirs laid on top, derived, and the warnings with their fixes.
 */
Custom customPalette(AirTokens::Theme base, const Colours& colours, Side side);
/** The palette alone, without the warnings: what the app draws for these colours. */
Palette customColours(AirTokens::Theme base, const Colours& colours, Side side);

/** Whether colour for seed leaves no warning that the seed causes (derive.Model.clean). */
bool clean(const Seeds& seeds, Side side, Seed seed, const QRgb colour);
/**
 * The nearest colour for seed that is clean: in lightness for a fill (darker first at each step),
 * in hue for the accent; found says whether there is one.
 */
QRgb fix(const Seeds& seeds, Side side, Seed seed, bool* found);

/** A person's colours of a side as the document names them (accent: #rrggbb); a name or value not known is left out. */
Colours coloursOf(const QMap<QString, QString>& seeds);
/** The same colours by name, #rrggbb in lower case. */
QMap<QString, QString> seedsOf(const Colours& colours);

/** The swatches of a seed in Your colours, as AirTokens::Derive::swatches holds them. */
QVector<AirTokens::Derive::Swatch> swatchesOf(Seed seed);

} // namespace Derive
} // namespace Air
