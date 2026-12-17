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

#include "airderive.h"

#include <QVarLengthArray>

#include <algorithm>
#include <cmath>
#include <cstring>
#include <iterator>

namespace Air {
namespace Derive {

namespace {

using AirTokens::Color;
namespace Spec = AirTokens::Derive;

// The constants of the reference, as Python computes them.
constexpr double pi = 3.14159265358979323846;
constexpr double degToRad = pi / 180.0;
constexpr double radToDeg = 180.0 / pi;
/** The ratio below which no ink of a theme reads a bubble at all (derive.Model.custom_palette). */
constexpr double readable = 4.5;
/** The slack of every comparison of the reference against a minimum. */
constexpr double slack = 1e-9;

/** A few demands, without the heap: no colour has more grounds than this in tokens.json. */
using Demands = QVarLengthArray<Demand, 24>;

int at(Color color)
{
    return static_cast<int>(color);
}

int at(Seed seed)
{
    return static_cast<int>(seed);
}

/** Python's float modulo: the sign of the divisor. */
double pyMod(double value, double by)
{
    double rest = std::fmod(value, by);
    if (rest != 0.0) {
        if ((by < 0.0) != (rest < 0.0)) {
            rest += by;
        }
    } else {
        rest = std::copysign(0.0, by);
    }
    return rest;
}

/** A channel as derive.to_hex writes it: rounded half to even, within 0 and 255. */
int channelOf(double value)
{
    return std::max(0, std::min(255, static_cast<int>(std::nearbyint(value))));
}

QRgb opaque(double red, double green, double blue)
{
    return qRgb(channelOf(red), channelOf(green), channelOf(blue));
}

double toLinear(int channel)
{
    const double c = channel / 255.0;
    return c <= 0.04045 ? c / 12.92 : std::pow((c + 0.055) / 1.055, 2.4);
}

double fromLinear(double c)
{
    c = c <= 0.0031308 ? 12.92 * c : 1.055 * std::pow(c, 1.0 / 2.4) - 0.055;
    return c * 255.0;
}

struct Linear
{
    double r;
    double g;
    double b;
};

Linear lchToLinear(double lightness, double chroma, double hue)
{
    const double a = chroma * std::cos(hue * degToRad);
    const double b = chroma * std::sin(hue * degToRad);
    const double l = std::pow(lightness + 0.3963377774 * a + 0.2158037573 * b, 3.0);
    const double m = std::pow(lightness - 0.1055613458 * a - 0.0638541728 * b, 3.0);
    const double s = std::pow(lightness - 0.0894841775 * a - 1.2914855480 * b, 3.0);
    return Linear{4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
                  -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
                  -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s};
}

bool inGamut(const Linear& rgb)
{
    const auto inside = [](double c) { return -1e-6 <= c && c <= 1.0 + 1e-6; };
    return inside(rgb.r) && inside(rgb.g) && inside(rgb.b);
}

double clamp(double value, double low, double high)
{
    return std::max(low, std::min(value, high));
}

double clamp01(double value)
{
    return std::max(0.0, std::min(1.0, value));
}

/** derive.shift: the lightness moved by dl, the chroma times cScale plus cAdd, the hue kept or given. */
QRgb shift(QRgb value, double dl, double cScale, double cAdd, const double* hue = nullptr)
{
    const Lch lch = toOklch(value);
    return fromOklch(lch.l + dl, std::max(0.0, lch.c * cScale + cAdd), hue ? *hue : lch.h);
}

QRgb withLightness(QRgb value, double lightness)
{
    const Lch lch = toOklch(value);
    return fromOklch(lightness, lch.c, lch.h);
}

bool holds(QRgb colour, const Demands& demands)
{
    for (const Demand& demand : demands) {
        if (worstContrast(colour, demand.ground) < demand.min) {
            return false;
        }
    }
    return true;
}

QRgb fitTo(QRgb fg, const Demands& demands, double step, bool* ok)
{
    const auto done = [ok](QRgb colour, bool found) {
        if (ok) {
            *ok = found;
        }
        return colour;
    };
    if (holds(fg, demands)) {
        return done(fg, true);
    }
    double grounds = 0.0;
    for (const Demand& demand : demands) {
        grounds += luminance(demand.ground);
    }
    const bool darker = grounds / demands.size() > 0.18;
    const Lch lch = toOklch(fg);
    double lightness = lch.l;
    while (0.0 <= lightness && lightness <= 1.0) {
        lightness += darker ? -step : step;
        const QRgb candidate = fromOklch(lightness, lch.c, lch.h);
        if (holds(candidate, demands)) {
            return done(candidate, true);
        }
    }
    return done(fromOklch(clamp01(lightness), lch.c, lch.h), false);
}

/** derive.nearest_lightness: the same hue and chroma at the nearest lightness that passes, darker first. */
template <typename Ok>
QRgb nearestLightness(QRgb value, const Ok& ok, double step, int steps, bool* found)
{
    *found = true;
    if (ok(value)) {
        return value;
    }
    const Lch lch = toOklch(value);
    for (int k = 1; k <= steps; ++k) {
        for (const double lightness : {lch.l - k * step, lch.l + k * step}) {
            if (0.0 <= lightness && lightness <= 1.0) {
                const QRgb candidate = fromOklch(lightness, lch.c, lch.h);
                if (ok(candidate)) {
                    return candidate;
                }
            }
        }
    }
    *found = false;
    return value;
}

const Palette& airPalette(bool dark)
{
    static const Palette light = [] {
        Palette made;
        std::copy(std::begin(AirTokens::lightColors), std::end(AirTokens::lightColors), made.begin());
        return made;
    }();
    static const Palette night = [] {
        Palette made;
        std::copy(std::begin(AirTokens::darkColors), std::end(AirTokens::darkColors), made.begin());
        return made;
    }();
    return dark ? night : light;
}

bool startsWith(Color color, const char* prefix)
{
    return std::strncmp(AirTokens::colorNames[at(color)], prefix, std::strlen(prefix)) == 0;
}

/** Whether a colour of the palette is made of the seed (derive.Model.seed_of). */
bool madeOf(Seed seed, Color color)
{
    switch (seed) {
    case Seed::BubbleOwn:
        return startsWith(color, "bubble-own") && color != Color::BubbleOwnLink;
    case Seed::BubbleOther:
        return startsWith(color, "bubble-other") && color != Color::BubbleOtherLink;
    case Seed::Accent:
        return color == Color::Accent || color == Color::MarkSeen || color == Color::SwitchOn
               || color == Color::BubbleOwnLink || color == Color::BubbleOtherLink;
    case Seed::Ground:
        return color == Color::ChatGround;
    }
    return false;
}

/**
 * Which of a person's colours a failing pair comes from: a fill and what is made of it, the accent and what is made
 * of it, the ground. A bubble the person set wins over the ground. False when none of theirs.
 */
bool seedOf(const Colours& custom, Color token, const Color* other, Seed* seed)
{
    for (const Seed candidate : {Seed::BubbleOwn, Seed::BubbleOther, Seed::Accent, Seed::Ground}) {
        if (custom[at(candidate)] != 0
            && (madeOf(candidate, token) || (other && madeOf(candidate, *other)))) {
            *seed = candidate;
            return true;
        }
    }
    return false;
}

Color fillOf(Seed seed)
{
    return seed == Seed::BubbleOwn ? Color::BubbleOwn : Color::BubbleOther;
}

double bestInk(const Palette& palette, Color fill)
{
    const QRgb ground = palette[at(fill)];
    return std::max(contrast(palette[at(Color::Ink)], ground),
                    contrast(palette[at(Color::OnInk)], ground));
}

/** The fills a bubble's inks stand on: its fill, plate and selected fill; theirs on selected and private too. */
Demands bubbleDemands(const Palette& p, bool own, double min)
{
    Demands demands;
    const Color fills[] = {own ? Color::BubbleOwn : Color::BubbleOther,
                           own ? Color::BubbleOwnPlate : Color::BubbleOtherPlate,
                           own ? Color::BubbleOwnSelected : Color::BubbleOtherSelected};
    for (const Color fill : fills) {
        demands.append(Demand{p[at(fill)], min});
    }
    if (!own) {
        demands.append(Demand{p[at(Color::Selected)], min});
        demands.append(Demand{p[at(Color::PrivateSoft)], min});
    }
    return demands;
}

/** Every colour of derive.fitted fitted to all its rules, a few rounds: one ground is another rule's ink. */
void applyRules(Palette& p)
{
    for (int round = 0; round < Spec::rounds; ++round) {
        for (const Color name : Spec::fitted) {
            Demands demands;
            for (const Spec::Rule& rule : Spec::rules) {
                if (rule.fg != name) {
                    continue;
                }
                for (int ground = 0; ground < rule.groundCount; ++ground) {
                    demands.append(Demand{p[at(rule.grounds[ground])], rule.min});
                }
            }
            if (!demands.isEmpty()) {
                p[at(name)] = fitTo(p[at(name)], demands, Spec::step, nullptr);
            }
        }
    }
}

/**
 * The track of a switch that is on: the accent at the lightness nearest its own that stands on the
 * grounds at 3:1 and under the white knob at 4.5:1; the track as it was when there is none.
 */
QRgb switchTrack(const Palette& p, QRgb accent)
{
    const QRgb knob = p[at(Spec::switchKnob)];
    const auto ok = [&p, knob](QRgb colour) {
        for (const Color ground : Spec::switchGrounds) {
            if (worstContrast(colour, p[at(ground)]) < Spec::switchMin) {
                return false;
            }
        }
        return worstContrast(knob, colour) >= Spec::switchKnobMin;
    };
    bool found = false;
    const QRgb track = nearestLightness(accent, ok, Spec::step, Spec::fixLightnessSteps, &found);
    return found ? track : p[at(Color::SwitchOn)];
}

QVector<Failure> ruleFailures(const Palette& p)
{
    QVector<Failure> failures;
    for (const Spec::Rule& rule : Spec::rules) {
        for (int ground = 0; ground < rule.groundCount; ++ground) {
            const double ratio = worstContrast(p[at(rule.fg)], p[at(rule.grounds[ground])]);
            if (ratio < rule.min - slack) {
                failures.append(Failure{rule.fg, rule.grounds[ground], ratio, rule.min});
            }
        }
    }
    return failures;
}

Seeds withColours(AirTokens::Theme base, const Colours& colours, Side side)
{
    Seeds seeds = themeSeeds(base, side);
    for (int seed = 0; seed < Spec::seedCount; ++seed) {
        if (colours[static_cast<size_t>(seed)] != 0) {
            seeds.colours[static_cast<size_t>(seed)] = colours[static_cast<size_t>(seed)];
        }
    }
    return seeds;
}

} // namespace

Lab toOklab(QRgb colour)
{
    const double r = toLinear(qRed(colour));
    const double g = toLinear(qGreen(colour));
    const double b = toLinear(qBlue(colour));
    double l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b;
    double m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b;
    double s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b;
    l = std::copysign(std::pow(std::fabs(l), 1.0 / 3.0), l);
    m = std::copysign(std::pow(std::fabs(m), 1.0 / 3.0), m);
    s = std::copysign(std::pow(std::fabs(s), 1.0 / 3.0), s);
    return Lab{0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
               1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
               0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s};
}

Lch toOklch(QRgb colour)
{
    const Lab lab = toOklab(colour);
    return Lch{lab.l, std::hypot(lab.a, lab.b), pyMod(std::atan2(lab.b, lab.a) * radToDeg, 360.0)};
}

QRgb fromOklch(double lightness, double chroma, double hue)
{
    lightness = clamp01(lightness);
    double high = std::max(0.0, chroma);
    Linear rgb = lchToLinear(lightness, high, hue);
    if (!inGamut(rgb)) {
        double low = 0.0;
        for (int step = 0; step < 24; ++step) {
            const double middle = (low + high) / 2;
            if (inGamut(lchToLinear(lightness, middle, hue))) {
                low = middle;
            } else {
                high = middle;
            }
        }
        rgb = lchToLinear(lightness, low, hue);
    }
    return opaque(fromLinear(clamp01(rgb.r)), fromLinear(clamp01(rgb.g)), fromLinear(clamp01(rgb.b)));
}

double luminance(QRgb colour)
{
    const auto channel = [](int value) {
        const double c = value / 255.0;
        return c <= 0.03928 ? c / 12.92 : std::pow((c + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * channel(qRed(colour)) + 0.7152 * channel(qGreen(colour))
           + 0.0722 * channel(qBlue(colour));
}

double contrast(QRgb fg, QRgb bg)
{
    const double a = luminance(fg);
    const double b = luminance(bg);
    return (std::max(a, b) + 0.05) / (std::min(a, b) + 0.05);
}

QRgb composite(QRgb top, QRgb bottom)
{
    const double t = qAlpha(top) / 255.0;
    return opaque(qRed(top) * t + qRed(bottom) * (1 - t), qGreen(top) * t + qGreen(bottom) * (1 - t),
                  qBlue(top) * t + qBlue(bottom) * (1 - t));
}

double worstContrast(QRgb fg, QRgb bg)
{
    const auto on = [fg](QRgb ground) {
        return contrast(qAlpha(fg) == 255 ? fg : composite(fg, ground), ground);
    };
    if (qAlpha(bg) == 255) {
        return on(bg);
    }
    return std::min(on(composite(bg, qRgb(0, 0, 0))), on(composite(bg, qRgb(255, 255, 255))));
}

double distance(QRgb a, QRgb b)
{
    const Lab one = toOklab(a);
    const Lab two = toOklab(b);
    return std::sqrt(std::pow(one.l - two.l, 2.0) + std::pow(one.a - two.a, 2.0)
                     + std::pow(one.b - two.b, 2.0));
}

double hueDistance(QRgb a, QRgb b)
{
    const Lab one = toOklab(a);
    const Lab two = toOklab(b);
    return std::hypot(one.a - two.a, one.b - two.b);
}

QRgb autoInk(QRgb fill, QRgb darkInk, QRgb lightInk)
{
    return contrast(lightInk, fill) > contrast(darkInk, fill) ? lightInk : darkInk;
}

QRgb fit(QRgb fg, const QVector<Demand>& demands, double step, bool* ok)
{
    Demands few;
    for (const Demand& demand : demands) {
        few.append(demand);
    }
    return fitTo(fg, few, step, ok);
}

Seeds themeSeeds(AirTokens::Theme theme, Side side)
{
    const Spec::Seeds& spec = Spec::themeSeeds[static_cast<int>(theme)][side == Side::Light ? 0 : 1];
    Seeds seeds;
    seeds.tinted = spec.tinted;
    seeds.hue = spec.hue;
    seeds.chroma = spec.chroma;
    std::copy(std::begin(spec.colors), std::end(spec.colors), seeds.colours.begin());
    return seeds;
}

Palette derivePalette(const Seeds& seeds, Side side, QVector<Failure>* failures)
{
    const bool dark = side != Side::Light;
    const bool black = side == Side::Black;
    const Palette& air = airPalette(dark);
    Palette p = air;
    if (seeds.tinted) {
        // The greys take the hue and the chroma times their weight; their lightness stays.
        for (const Spec::Amount& weight : Spec::neutralWeight) {
            p[at(weight.color)] =
                shift(air[at(weight.color)], 0.0, 0.0, seeds.chroma * weight.value, &seeds.hue);
        }
    }
    if (black) {
        for (const Spec::Amount& level : Spec::blackLightness) {
            p[at(level.color)] = withLightness(p[at(level.color)], level.value);
        }
    }
    const QRgb accent = seeds.colours[at(Seed::Accent)];
    const QRgb ownSeed = seeds.colours[at(Seed::BubbleOwn)];
    const QRgb otherSeed = seeds.colours[at(Seed::BubbleOther)];
    const QRgb groundSeed = seeds.colours[at(Seed::Ground)];
    if (accent != 0) {
        const Lch lch = toOklch(accent);
        if (ownSeed == 0) {
            const Spec::OwnBubble& own = Spec::ownBubble[static_cast<int>(side)];
            p[at(Color::BubbleOwn)] =
                fromOklch(own.lightness, clamp(lch.c * own.chroma, own.low, own.high), lch.h);
        }
        p[at(Color::MarkSeen)] =
            fromOklch(Spec::seenLightness[dark ? 1 : 0],
                      clamp(lch.c, Spec::seenChromaLow, Spec::seenChromaHigh), lch.h);
        p[at(Color::Accent)] = accent;
    }
    if (ownSeed != 0) {
        p[at(Color::BubbleOwn)] = ownSeed;
    }
    if (otherSeed != 0) {
        p[at(Color::BubbleOther)] = otherSeed;
    }
    p[at(Color::ChatGround)] = groundSeed != 0 ? groundSeed : p[at(Color::Bg)];

    const bool changed = accent != 0 || seeds.tinted || black;
    // Plates and selected fills are steps of their bubble: a plate towards the ground, selected away.
    for (const bool own : {true, false}) {
        const QRgb seed = own ? ownSeed : otherSeed;
        if (!changed && seed == 0) {
            continue;
        }
        const Color fillRole = own ? Color::BubbleOwn : Color::BubbleOther;
        const Color plateRole = own ? Color::BubbleOwnPlate : Color::BubbleOtherPlate;
        const Color selectedRole = own ? Color::BubbleOwnSelected : Color::BubbleOtherSelected;
        const QRgb fill = p[at(fillRole)];
        const double fl = toOklch(fill).l;
        double plateDl = fl < 0.5 ? Spec::plateOnDark : Spec::plateOnLight;
        double selectedDl = fl < 0.5 ? Spec::selectedOnDark : Spec::selectedOnLight;
        if (!own && seed == 0) {
            plateDl = toOklch(p[at(plateRole)]).l - fl;
            selectedDl = toOklch(p[at(selectedRole)]).l - fl;
        }
        p[at(plateRole)] = shift(fill, plateDl, Spec::plateChroma, 0.0);
        p[at(selectedRole)] = shift(fill, selectedDl, Spec::selectedChroma, 0.0);
    }

    // The inks of a bubble: the theme's dark or light ink, whichever reads, at the ink rule; meta as faint as its
    // rule allows in the hue of its bubble; links in the accent at the ink rule, since a link is message text.
    for (const bool own : {true, false}) {
        if (!changed && (own ? ownSeed : otherSeed) == 0) {
            continue;
        }
        const QRgb fill = p[at(own ? Color::BubbleOwn : Color::BubbleOther)];
        const QRgb darkInk = dark ? p[at(Color::OnInk)] : p[at(Color::Ink)];
        const QRgb lightInk = dark ? p[at(Color::Ink)] : p[at(Color::OnInk)];
        const QRgb ink = fitTo(autoInk(fill, darkInk, lightInk),
                               bubbleDemands(p, own, Spec::bubbleInk), Spec::step, nullptr);
        p[at(own ? Color::BubbleOwnInk : Color::BubbleOtherInk)] = ink;
        const Lch lch = toOklch(fill);
        p[at(own ? Color::BubbleOwnMeta : Color::BubbleOtherMeta)] =
            fitTo(fromOklch(lch.l,
                            clamp(lch.c * Spec::metaChroma, Spec::metaChromaLow, Spec::metaChromaHigh),
                            lch.h),
                  bubbleDemands(p, own, Spec::metaTarget), Spec::step, nullptr);
        p[at(own ? Color::BubbleOwnLink : Color::BubbleOtherLink)] =
            accent != 0 ? fitTo(accent, bubbleDemands(p, own, Spec::bubbleLink), Spec::step, nullptr)
                        : ink;
    }

    // Without an accent seed the accent is Air's own, a colour of tokens.json since the redesign v2 (16.12.2026),
    // fitted by its rules like any other; before, it was the ink (derive.py derive_palette).
    applyRules(p);
    if (accent != 0) {
        p[at(Color::SwitchOn)] = switchTrack(p, accent);
    }
    if (failures) {
        *failures = ruleFailures(p);
    }
    return p;
}

QVector<SeparationFailure> separationFailures(const Palette& palette)
{
    QVector<SeparationFailure> out;
    for (const Spec::Separation& rule : Spec::separation) {
        for (int from = 0; from < rule.fromCount; ++from) {
            const QRgb fill = palette[at(rule.fill)];
            const QRgb other = palette[at(rule.from[from])];
            const double gap = rule.colourOnly ? hueDistance(fill, other) : distance(fill, other);
            if (gap < rule.min - slack) {
                out.append(SeparationFailure{rule.warning, rule.fill, rule.from[from], gap, rule.min});
            }
        }
    }
    return out;
}

bool clean(const Seeds& seeds, Side side, Seed seed, const QRgb colour)
{
    Seeds trial = seeds;
    trial.colours[at(seed)] = colour;
    QVector<Failure> failures;
    const Palette palette = derivePalette(trial, side, &failures);
    Colours mine = Colours();
    mine[at(seed)] = colour;
    if ((seed == Seed::BubbleOwn || seed == Seed::BubbleOther)
        && bestInk(palette, fillOf(seed)) < Spec::bubbleInk) {
        return false;
    }
    Seed found = Seed::Accent;
    for (const SeparationFailure& failure : separationFailures(palette)) {
        if (seedOf(mine, failure.fill, &failure.other, &found)) {
            return false;
        }
    }
    for (const Failure& failure : failures) {
        if (seedOf(mine, failure.fg, &failure.ground, &found)) {
            return false;
        }
    }
    return true;
}

QRgb fix(const Seeds& seeds, Side side, Seed seed, bool* found)
{
    const QRgb colour = seeds.colours[at(seed)];
    if (seed == Seed::Accent) {
        const Lch lch = toOklch(colour);
        for (int k = 1; k <= Spec::fixHueSteps; ++k) {
            for (const double hue : {pyMod(lch.h + k, 360.0), pyMod(lch.h - k, 360.0)}) {
                const QRgb candidate = fromOklch(lch.l, lch.c, hue);
                if (clean(seeds, side, seed, candidate)) {
                    *found = true;
                    return candidate;
                }
            }
        }
        *found = false;
        return colour;
    }
    const auto ok = [&seeds, side, seed](QRgb candidate) {
        return clean(seeds, side, seed, candidate);
    };
    return nearestLightness(colour, ok, Spec::step, Spec::fixLightnessSteps, found);
}

Custom customPalette(AirTokens::Theme base, const Colours& colours, Side side)
{
    const Seeds seeds = withColours(base, colours, side);
    QVector<Failure> failures;
    Custom out;
    out.palette = derivePalette(seeds, side, &failures);
    QVector<Warning> found;
    for (const Seed role : {Seed::BubbleOwn, Seed::BubbleOther}) {
        if (colours[at(role)] == 0) {
            continue;
        }
        const double best = bestInk(out.palette, fillOf(role));
        if (best < Spec::bubbleInk) {
            Warning warning;
            warning.code = best < readable ? Code::Unreadable : Code::HardToRead;
            warning.seed = role;
            warning.token = fillOf(role);
            warning.value = best;
            warning.min = Spec::bubbleInk;
            found.append(warning);
        }
    }
    for (const SeparationFailure& failure : separationFailures(out.palette)) {
        Seed seed = Seed::Accent;
        if (seedOf(colours, failure.fill, &failure.other, &seed)) {
            Warning warning;
            warning.code = failure.code;
            warning.seed = seed;
            warning.token = failure.fill;
            warning.hasAgainst = true;
            warning.against = failure.other;
            warning.value = failure.gap;
            warning.min = failure.min;
            found.append(warning);
        }
    }
    for (const Failure& failure : failures) {
        Seed seed = Seed::Accent;
        if (!seedOf(colours, failure.fg, &failure.ground, &seed)) {
            continue;
        }
        const bool already =
            std::any_of(found.cbegin(), found.cend(),
                        [seed](const Warning& warning) { return warning.seed == seed; });
        if (!already) {
            Warning warning;
            warning.code = Code::Marks;
            warning.seed = seed;
            warning.token = failure.fg;
            warning.hasAgainst = true;
            warning.against = failure.ground;
            warning.value = failure.ratio;
            warning.min = failure.min;
            found.append(warning);
        }
    }
    // One per seed and code; the fix of a seed found once.
    bool fixed[Spec::seedCount] = {};
    bool fixFound[Spec::seedCount] = {};
    QRgb fixes[Spec::seedCount] = {};
    for (const Warning& warning : found) {
        const bool seen =
            std::any_of(out.warnings.cbegin(), out.warnings.cend(), [&warning](const Warning& kept) {
                return kept.seed == warning.seed && kept.code == warning.code;
            });
        if (seen) {
            continue;
        }
        const int seed = at(warning.seed);
        if (!fixed[seed]) {
            fixes[seed] = fix(seeds, side, warning.seed, &fixFound[seed]);
            fixed[seed] = true;
        }
        Warning kept = warning;
        kept.hasFix = fixFound[seed];
        kept.fix = fixFound[seed] ? fixes[seed] : 0;
        out.warnings.append(kept);
    }
    return out;
}

Palette customColours(AirTokens::Theme base, const Colours& colours, Side side)
{
    return derivePalette(withColours(base, colours, side), side);
}

Colours coloursOf(const QMap<QString, QString>& seeds)
{
    Colours out = Colours();
    for (int seed = 0; seed < Spec::seedCount; ++seed) {
        const QString value = seeds.value(QLatin1String(Spec::seedNames[seed]));
        if (value.size() != 7 || value.at(0) != QLatin1Char('#')) {
            continue;
        }
        uint rgb = 0;
        bool ok = true;
        for (int index = 1; index < value.size() && ok; ++index) {
            const int digit = QStringLiteral("0123456789abcdef").indexOf(value.at(index).toLower());
            ok = digit >= 0;
            rgb = rgb * 16 + static_cast<uint>(std::max(digit, 0));
        }
        if (ok) {
            out[static_cast<size_t>(seed)] = 0xff000000u | rgb;
        }
    }
    return out;
}

QMap<QString, QString> seedsOf(const Colours& colours)
{
    QMap<QString, QString> out;
    for (int seed = 0; seed < Spec::seedCount; ++seed) {
        const QRgb colour = colours[static_cast<size_t>(seed)];
        if (colour != 0) {
            out.insert(QLatin1String(Spec::seedNames[seed]),
                       QStringLiteral("#%1").arg(colour & 0xffffffu, 6, 16, QLatin1Char('0')));
        }
    }
    return out;
}

QVector<AirTokens::Derive::Swatch> swatchesOf(Seed seed)
{
    const Spec::SwatchSpec& spec = Spec::swatchSpecs[at(seed)];
    QVector<AirTokens::Derive::Swatch> out;
    for (int index = spec.first; index < spec.first + spec.count; ++index) {
        out.append(Spec::swatches[index]);
    }
    return out;
}

} // namespace Derive
} // namespace Air
