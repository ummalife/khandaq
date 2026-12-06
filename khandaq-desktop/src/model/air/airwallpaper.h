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

#include "src/model/air/airderive.h"
#include "src/widget/air/airtokens.h"

#include <QJsonObject>
#include <QJsonValue>
#include <QRgb>
#include <QString>
#include <QVector>

#include <array>

/**
 * KHANDAQ (task 16, stage 3): the chat wallpapers of design/DESIGN.md, "Chat backgrounds": an entry
 * of the appearance document read as every client reads it, the colours a wallpaper shows over the
 * palette in force, and the fit that keeps both bubbles apart from them. The port of
 * derive.read_background, resolve_background, pattern_alpha, with_alpha, ground_of, gradient_stops,
 * background_samples and fit_background (tools/appearance/derive.py) on the constants
 * gen-design-tokens.py writes into AirTokens::Backgrounds, tested against the vectors "backgrounds"
 * of tools/appearance/theme_vectors.json. Part 2: a wallpaper for one chat (write_chat_background,
 * reset_chat_background), the solid colour per side and the default intensity of each pattern.
 */
namespace Air {
namespace Wallpaper {

using Palette = Air::Derive::Palette;
using Side = AirTokens::Side;

enum class Kind
{
    None,
    Solid,
    Gradient,
    Pattern,
    Photo
};

enum class Gradient
{
    Linear,
    Radial
};

// After Kind, whose Pattern would shadow it (-Wshadow, an error in the strict Windows build).
using Pattern = AirTokens::Backgrounds::Pattern;

/**
 * A solid colour (a chat's own, part 2): one colour for the light side and one for the night side
 * (dark and black), each opaque.
 */
struct SolidColour
{
    QRgb light = 0;
    QRgb dark = 0;

    /** The colour of a side: the light one, or the dark one for dark and black. */
    QRgb on(Side side) const;
    bool operator==(const SolidColour& other) const;
    bool operator!=(const SolidColour& other) const;
};

/**
 * A wallpaper as a client draws it: its kind and the fields of that kind, each within its range;
 * the fields of other kinds keep their defaults and are never compared or written.
 */
struct Entry
{
    Kind kind = Kind::None;
    /** A solid colour, per side (a side the document wrote no well formed colour for takes the other's). */
    SolidColour colour;
    Gradient gradient = Gradient::Linear;
    Pattern pattern = Pattern::Khatam;
    double intensity = AirTokens::Backgrounds::defaultIntensity;
    double scale = AirTokens::Backgrounds::defaultScale;
    /** How far the ground's OKLCH lightness moves: a solid, a gradient and a pattern. */
    double brightness = AirTokens::Backgrounds::defaultBrightness;
    /** A photo: its file's id, 16 lower case hexadecimal digits. */
    QString photo;
    double dimLight = AirTokens::Backgrounds::defaultDimLight;
    double dimDark = AirTokens::Backgrounds::defaultDimDark;
    int blur = 0;
    /**
     * KHANDAQ (task 16, stage 3, part 3): a photo's two samples, the darkest and the lightest
     * (derive.stored_samples, derive.photo_samples), opaque; none when the entry holds no two well
     * formed colours, and the screen takes them again from the file. They follow from the picture,
     * so they are never compared.
     */
    QVector<QRgb> samples;

    /** Equal kinds with equal fields of that kind. */
    bool operator==(const Entry& other) const;
    bool operator!=(const Entry& other) const;
};

/** A number of the document as the reference rounds it: to 4 decimals. */
double rounded(double value);

/**
 * An entry of the document (derive.read_background): a kind not known, a solid without its colour,
 * a pattern not in the set and a photo without a well formed id read as none; numbers are clamped
 * to their ranges, a missing one takes its default (a pattern's own, defaultIntensityOf). A solid's
 * colour is {"light", "dark"} or one colour for both; a side without a well formed one takes the
 * other's.
 */
Entry read(const QJsonValue& stored);
/** The entry as the reference reads it: {"kind", ...the fields of its kind}; a solid's colour {"light", "dark"}. */
QJsonObject toJson(const Entry& entry);
/**
 * The entry written over kept, what the document holds now (derive.write_entry): the fields of its
 * kind, none of another kind, and every key this version does not know as it was. A photo writes
 * its samples when it has two; without them it keeps those stored.
 */
QJsonObject write(const Entry& entry, const QJsonObject& kept);
/**
 * KHANDAQ (task 16, stage 3, part 3): the samples a photo entry keeps (derive.stored_samples):
 * exactly two well formed #rrggbb, opaque; anything else is none.
 */
QVector<QRgb> storedSamples(const QJsonValue& stored);
/**
 * Apply on the screen of every chat (derive.write_background): `background` written as write says, the rest of the
 * document, `chats` included, as it was.
 */
QJsonObject writeBackground(const QJsonObject& document, const Entry& chosen);
/**
 * Apply on a chat's screen (derive.write_chat_background): the chat's entry in `chats` under its key in upper case,
 * written over the entry stored under any spelling of that key (the upper case one first) as write says; every other
 * spelling goes, the rest of the document stays.
 */
QJsonObject writeChatBackground(const QJsonObject& document, const QString& chatKey,
                                const Entry& chosen);
/**
 * Reset for this chat, and a chat that goes (derive.reset_chat_background): every spelling of the chat's key leaves
 * `chats`; an empty `chats` stays an empty object, a document without one stays as it was.
 */
QJsonObject resetChatBackground(const QJsonObject& document, const QString& chatKey);

/** The wallpaper under a conversation (derive.resolve_background): chat is true for the chat's own entry. */
struct Resolved
{
    bool chat = false;
    Entry entry;
};
/**
 * The chat's own entry in "chats" (its key in any case), else "background", the wallpaper of every
 * chat, else none. A chat's entry that is no object is passed over.
 */
Resolved resolve(const QJsonObject& document, const QString& chatKey);

QString patternId(Pattern pattern);
/** The pattern of an id of the set; false for another. */
bool patternOf(const QString& id, Pattern* pattern);
/**
 * A pattern's intensity when none is set (derive.default_intensity): its own default
 * (backgrounds.defaults.pattern-intensity, aurora's 0.4), else that of every pattern.
 */
double defaultIntensityOf(Pattern pattern);
/**
 * The Solid colour tile with no colour of its own: the ground swatch of Your colours at
 * backgrounds.defaults.solid-hue, its light and dark colour.
 */
SolidColour defaultSolidColour();

/** The alpha of a pattern's ink at an intensity (derive.pattern_alpha). */
double patternAlpha(double intensity);
/** colour with the alpha given, as a byte rounded half to even (derive.with_alpha). */
QRgb withAlpha(QRgb colour, double alpha);
/** The ground a wallpaper stands on: chatGround, its OKLCH lightness moved by brightness (derive.ground_of). */
QRgb groundOf(QRgb chatGround, double brightness);
/**
 * The two stops of a gradient (derive.gradient_stops): the ground and the ground's lightness in the
 * hue of our bubble (of the accent when our bubble has next to no colour), its chroma lowered until
 * both bubbles stand apart from it; the ground twice when none does.
 */
std::array<QRgb, 2> gradientStops(const Palette& palette, double brightness);
/**
 * The colours a wallpaper shows, which both bubbles must stand apart from
 * (derive.background_samples); a photo's two samples are given, its file is not read here.
 */
QVector<QRgb> samples(const Palette& palette, const Entry& entry, Side side,
                      const QVector<QRgb>& photoSamples = QVector<QRgb>());
/** Whether both bubbles stand the separation of "blends" from every colour given. */
bool apart(const Palette& palette, const QVector<QRgb>& colours);
/** Whether the bubbles blend into the wallpaper: they do not stand apart from what it shows. */
bool blends(const Palette& palette, const Entry& entry, Side side,
            const QVector<QRgb>& photoSamples = QVector<QRgb>());

enum class Setting
{
    Brightness,
    Intensity,
    Dim
};

/** A setting the fit moved, from the person's value to the value drawn. */
struct Moved
{
    Setting setting;
    double from;
    double to;
    /** fitBoth: the sides that blended when the setting began to move, light first. */
    QVector<Side> sides;
    bool operator==(const Moved& other) const;
};

/** A side the bubbles still blend on, and for a solid colour the fix of a ground seed there, if there is one. */
struct Blend
{
    Side side = Side::Light;
    bool hasFix = false;
    QRgb fix = 0;
};

struct Fit
{
    /** The wallpaper drawn. */
    Entry drawn;
    /** What moved, in that order. */
    QVector<Moved> moved;
    /** The sides where nothing more could move and the bubbles still blend: the warning "blends" stays. */
    QVector<Blend> blending;
};

/**
 * Keeps both bubbles apart from a wallpaper on one side (derive.fit_background): the brightness back towards 0
 * first, then a pattern's intensity down or a photo's dim of that side up. seeds are those of the side the palette
 * was derived from, for the fix of a solid colour; Air's when none are given.
 */
Fit fit(const Palette& palette, const Entry& entry, Side side,
        const QVector<QRgb>& photoSamples = QVector<QRgb>(),
        const Air::Derive::Seeds* seeds = nullptr);
/**
 * What Apply writes (derive.fit_both): the entry holds one brightness and one intensity for both
 * sides, so the light side and the night side in force (dark, or black) are fitted at once: a
 * shared setting moves until the bubbles stand apart on both, the brightness first; a photo's dim
 * moves on each side by itself. The seeds are those each palette was derived from; Air's where none
 * are given.
 */
Fit fitBoth(const Palette& light, const Palette& night, Side nightSide, const Entry& entry,
            const QVector<QRgb>& photoSamples = QVector<QRgb>(),
            const Air::Derive::Seeds* lightSeeds = nullptr,
            const Air::Derive::Seeds* nightSeeds = nullptr);

/**
 * The fix the warning of a solid colour offers on a side (derive.fit_both, warnings[].fix by side): the nearest
 * colour of the ground seed that clears its warnings, with the colour of that side laid on seeds (Air's when none
 * are given); false when there is none.
 */
bool solidFix(const Entry& entry, Side side, const Air::Derive::Seeds* seeds, QRgb* fix);

/**
 * What Chat wallpaper carries from one tile to the next (derive.carry_settings): the settings as
 * the sliders show them, the brightness of a gradient, a pattern or a solid colour, the intensity
 * and the scale of a pattern; one a kind has not stays from before.
 */
struct Carried
{
    bool hasBrightness = false;
    double brightness = AirTokens::Backgrounds::defaultBrightness;
    bool hasIntensity = false;
    double intensity = AirTokens::Backgrounds::defaultIntensity;
    bool hasScale = false;
    double scale = AirTokens::Backgrounds::defaultScale;
};
Carried carrySettings(const Carried& before, const Entry& shown);
/**
 * The entry a tile shows and a tap chooses (derive.tile_entry): its kind (none, gradient, pattern,
 * or on a chat's screen a solid colour) with the settings carried, the defaults for any not carried
 * yet (a pattern's own intensity). A solid colour takes colour: the chat's own or the one chosen on
 * the screen; none given, defaultSolidColour.
 */
Entry tileEntry(const Carried& carried, Kind kind, Gradient gradient = Gradient::Linear,
                Pattern pattern = Pattern::Khatam, const SolidColour* colour = nullptr);

} // namespace Wallpaper
} // namespace Air
