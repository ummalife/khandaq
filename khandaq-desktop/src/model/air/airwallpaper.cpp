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

#include "airwallpaper.h"

#include <QJsonArray>
#include <QLatin1String>

#include <algorithm>
#include <cmath>
#include <initializer_list>

namespace Air {
namespace Wallpaper {

namespace {

namespace Spec = AirTokens::Backgrounds;
using AirTokens::Color;

const QLatin1String kindKey{"kind"};
const QLatin1String colourKey{"colour"};
const QLatin1String gradientKey{"gradient"};
const QLatin1String patternKey{"pattern"};
const QLatin1String intensityKey{"intensity"};
const QLatin1String scaleKey{"scale"};
const QLatin1String brightnessKey{"brightness"};
const QLatin1String photoKey{"photo"};
const QLatin1String dimKey{"dim"};
const QLatin1String blurKey{"blur"};
const QLatin1String samplesKey{"samples"};
const QLatin1String lightKey{"light"};
const QLatin1String darkKey{"dark"};
const QLatin1String chatsKey{"chats"};
const QLatin1String backgroundKey{"background"};

/** Every field of an entry this version knows, of every kind: a write leaves only those of its kind. */
const char* const knownFields[] = {"colour",     "gradient", "pattern", "intensity", "scale",
                                   "brightness", "photo",    "dim",     "blur",      "samples"};

/** The slack of every comparison of the reference against a minimum. */
constexpr double slack = 1e-9;

const char* kindName(Kind kind)
{
    switch (kind) {
    case Kind::Solid:
        return "solid";
    case Kind::Gradient:
        return "gradient";
    case Kind::Pattern:
        return "pattern";
    case Kind::Photo:
        return "photo";
    case Kind::None:
        break;
    }
    return "none";
}

QRgb at(const Palette& palette, Color color)
{
    return palette[static_cast<size_t>(color)];
}

/** A number of the document within its range; anything that is not a number reads as the default. */
double numberOf(const QJsonValue& value, double low, double high, double fallback)
{
    if (!value.isDouble() || std::isnan(value.toDouble())) {
        return fallback;
    }
    return std::max(low, std::min(value.toDouble(), high));
}

/** "#" and six hexadecimal digits, in any case. */
bool isColour(const QString& value)
{
    if (value.size() != 7 || value.at(0) != QLatin1Char('#')) {
        return false;
    }
    for (int index = 1; index < value.size(); ++index) {
        const ushort code = value.at(index).unicode();
        const bool digit = (code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')
                           || (code >= 'A' && code <= 'F');
        if (!digit) {
            return false;
        }
    }
    return true;
}

/** The id of a photo: 16 lower case hexadecimal digits. */
bool isPhotoId(const QString& value)
{
    if (value.size() != 16) {
        return false;
    }
    for (const QChar character : value) {
        const ushort code = character.unicode();
        if (!((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f'))) {
            return false;
        }
    }
    return true;
}

QString hexOf(QRgb colour)
{
    return QStringLiteral("#%1").arg(colour & 0xffffffu, 6, 16, QLatin1Char('0'));
}

/** A colour of the document, "#" and six hexadecimal digits in any case; false for anything else. */
bool colourOf(const QJsonValue& value, QRgb* colour)
{
    if (!value.isString() || !isColour(value.toString())) {
        return false;
    }
    const QString hex = value.toString();
    *colour = qRgb(hex.mid(1, 2).toInt(nullptr, 16), hex.mid(3, 2).toInt(nullptr, 16),
                   hex.mid(5, 2).toInt(nullptr, 16));
    return true;
}

/** The separation the bubbles keep from a wallpaper: the rule of "blends". */
double blendsMin()
{
    for (const AirTokens::Derive::Separation& rule : AirTokens::Derive::separation) {
        if (rule.warning == AirTokens::Derive::Warning::Blends) {
            return rule.min;
        }
    }
    return 0.0;
}

/** A side fitted: its palette and the seeds it was derived from (none: Air's). */
struct SideOf
{
    Side side;
    const Palette* palette;
    const Air::Derive::Seeds* seeds;
};
} // namespace

QRgb SolidColour::on(Side side) const
{
    return side == Side::Light ? light : dark;
}

bool SolidColour::operator==(const SolidColour& other) const
{
    return light == other.light && dark == other.dark;
}

bool SolidColour::operator!=(const SolidColour& other) const
{
    return !(*this == other);
}

bool Entry::operator==(const Entry& other) const
{
    if (kind != other.kind) {
        return false;
    }
    switch (kind) {
    case Kind::Solid:
        return colour == other.colour && brightness == other.brightness;
    case Kind::Gradient:
        return gradient == other.gradient && brightness == other.brightness;
    case Kind::Pattern:
        return pattern == other.pattern && intensity == other.intensity && scale == other.scale
               && brightness == other.brightness;
    case Kind::Photo:
        return photo == other.photo && dimLight == other.dimLight && dimDark == other.dimDark
               && blur == other.blur;
    case Kind::None:
        break;
    }
    return true;
}

bool Entry::operator!=(const Entry& other) const
{
    return !(*this == other);
}

bool Moved::operator==(const Moved& other) const
{
    return setting == other.setting && from == other.from && to == other.to && sides == other.sides;
}

double rounded(double value)
{
    // Python's round(value, 4), for the numbers of a document: away from a tie, the nearest.
    return std::nearbyint(value * 10000.0) / 10000.0;
}

QString patternId(Pattern pattern)
{
    const int index = static_cast<int>(pattern);
    return index >= 0 && index < Spec::patternCount ? QLatin1String(Spec::patternIds[index])
                                                    : QString();
}

double defaultIntensityOf(Pattern pattern)
{
    const int index = static_cast<int>(pattern);
    return index >= 0 && index < Spec::patternCount ? Spec::patternDefaultIntensity[index]
                                                    : Spec::defaultIntensity;
}

SolidColour defaultSolidColour()
{
    SolidColour out;
    for (const AirTokens::Derive::Swatch& swatch :
         Air::Derive::swatchesOf(Air::Derive::Seed::Ground)) {
        if (swatch.hue == Spec::defaultSolidHue) {
            out.light = swatch.light;
            out.dark = swatch.dark;
            break;
        }
    }
    return out;
}

bool patternOf(const QString& id, Pattern* pattern)
{
    for (int index = 0; index < Spec::patternCount; ++index) {
        if (id == QLatin1String(Spec::patternIds[index])) {
            if (pattern) {
                *pattern = static_cast<Pattern>(index);
            }
            return true;
        }
    }
    return false;
}

Entry read(const QJsonValue& stored)
{
    const QJsonObject entry = stored.toObject();
    const QString kind = entry.value(kindKey).toString();
    Entry out;
    const double brightness = rounded(numberOf(entry.value(brightnessKey), Spec::brightnessMin,
                                               Spec::brightnessMax, Spec::defaultBrightness));
    if (kind == QLatin1String(kindName(Kind::Solid))) {
        // One colour for both sides, or one per side; a side without a well formed colour takes the other's.
        const QJsonValue colour = entry.value(colourKey);
        const QJsonValue light = colour.isObject() ? colour.toObject().value(lightKey) : colour;
        const QJsonValue dark = colour.isObject() ? colour.toObject().value(darkKey) : colour;
        const bool hasLight = colourOf(light, &out.colour.light);
        const bool hasDark = colourOf(dark, &out.colour.dark);
        if (!hasLight && !hasDark) {
            return Entry();
        }
        if (!hasLight) {
            out.colour.light = out.colour.dark;
        } else if (!hasDark) {
            out.colour.dark = out.colour.light;
        }
        out.kind = Kind::Solid;
        out.brightness = brightness;
    } else if (kind == QLatin1String(kindName(Kind::Gradient))) {
        out.kind = Kind::Gradient;
        out.gradient = entry.value(gradientKey).toString() == QLatin1String("radial")
                           ? Gradient::Radial
                           : Gradient::Linear;
        out.brightness = brightness;
    } else if (kind == QLatin1String(kindName(Kind::Pattern))) {
        if (!entry.value(patternKey).isString()
            || !patternOf(entry.value(patternKey).toString(), &out.pattern)) {
            return Entry();
        }
        out.kind = Kind::Pattern;
        out.intensity = rounded(numberOf(entry.value(intensityKey), Spec::intensityMin,
                                         Spec::intensityMax, defaultIntensityOf(out.pattern)));
        out.scale = rounded(
            numberOf(entry.value(scaleKey), Spec::scaleMin, Spec::scaleMax, Spec::defaultScale));
        out.brightness = brightness;
    } else if (kind == QLatin1String(kindName(Kind::Photo))) {
        const QJsonValue photo = entry.value(photoKey);
        if (!photo.isString() || !isPhotoId(photo.toString())) {
            return Entry();
        }
        out.kind = Kind::Photo;
        out.photo = photo.toString();
        // A number holds for both sides, an object gives each its own.
        const QJsonValue dim = entry.value(dimKey);
        const QJsonValue light = dim.isObject() ? dim.toObject().value(lightKey) : dim;
        const QJsonValue dark = dim.isObject() ? dim.toObject().value(darkKey) : dim;
        out.dimLight = rounded(numberOf(light, Spec::dimMin, Spec::dimMax, Spec::defaultDimLight));
        out.dimDark = rounded(numberOf(dark, Spec::dimMin, Spec::dimMax, Spec::defaultDimDark));
        out.blur = static_cast<int>(std::nearbyint(
            numberOf(entry.value(blurKey), Spec::blurMin, Spec::blurMax, Spec::defaultBlur)));
        out.samples = storedSamples(entry);
    }
    return out;
}

QJsonObject toJson(const Entry& entry)
{
    QJsonObject out;
    out.insert(kindKey, QLatin1String(kindName(entry.kind)));
    switch (entry.kind) {
    case Kind::Solid: {
        QJsonObject colour;
        colour.insert(lightKey, hexOf(entry.colour.light));
        colour.insert(darkKey, hexOf(entry.colour.dark));
        out.insert(colourKey, colour);
        out.insert(brightnessKey, entry.brightness);
        break;
    }
    case Kind::Gradient:
        out.insert(gradientKey, entry.gradient == Gradient::Radial ? QStringLiteral("radial")
                                                                   : QStringLiteral("linear"));
        out.insert(brightnessKey, entry.brightness);
        break;
    case Kind::Pattern:
        out.insert(patternKey, patternId(entry.pattern));
        out.insert(intensityKey, entry.intensity);
        out.insert(scaleKey, entry.scale);
        out.insert(brightnessKey, entry.brightness);
        break;
    case Kind::Photo: {
        out.insert(photoKey, entry.photo);
        QJsonObject dim;
        dim.insert(lightKey, entry.dimLight);
        dim.insert(darkKey, entry.dimDark);
        out.insert(dimKey, dim);
        out.insert(blurKey, entry.blur);
        break;
    }
    case Kind::None:
        break;
    }
    return out;
}

QJsonObject write(const Entry& entry, const QJsonObject& kept)
{
    QJsonObject out = kept;
    for (const char* const field : knownFields) {
        // A photo's samples belong to its picture: without two of its own it keeps those stored.
        if (entry.kind == Kind::Photo && entry.samples.size() != 2
            && QLatin1String(field) == samplesKey) {
            continue;
        }
        out.remove(QLatin1String(field));
    }
    const QJsonObject fields = toJson(entry);
    for (auto field = fields.constBegin(); field != fields.constEnd(); ++field) {
        out.insert(field.key(), field.value());
    }
    if (entry.kind == Kind::Photo && entry.samples.size() == 2) {
        out.insert(samplesKey, QJsonArray{hexOf(entry.samples.at(0)), hexOf(entry.samples.at(1))});
    }
    return out;
}

QVector<QRgb> storedSamples(const QJsonValue& stored)
{
    // Exactly two well formed colours, else none: the screen takes them again from the file.
    const QJsonValue value = stored.toObject().value(samplesKey);
    const QJsonArray list = value.toArray();
    if (!value.isArray() || list.size() != 2) {
        return {};
    }
    QVector<QRgb> out;
    for (const QJsonValue& one : list) {
        QRgb colour = 0;
        if (!colourOf(one, &colour)) {
            return {};
        }
        out.append(colour);
    }
    return out;
}

QJsonObject writeBackground(const QJsonObject& document, const Entry& chosen)
{
    QJsonObject out = document;
    out.insert(backgroundKey, write(chosen, document.value(backgroundKey).toObject()));
    return out;
}

QJsonObject writeChatBackground(const QJsonObject& document, const QString& chatKey,
                                const Entry& chosen)
{
    QJsonObject out = document;
    const QString key = chatKey.toUpper();
    QJsonObject chats = document.value(chatsKey).toObject();
    // The entry under the key in upper case, else under another spelling of it; every spelling goes.
    QJsonObject stored;
    bool found = false;
    const QStringList names = chats.keys();
    for (const QString& name : names) {
        if (name.toUpper() != key) {
            continue;
        }
        const QJsonValue entry = chats.take(name);
        if (entry.isObject() && (!found || name == key)) {
            stored = entry.toObject();
            found = true;
        }
    }
    chats.insert(key, write(chosen, stored));
    out.insert(chatsKey, chats);
    return out;
}

QJsonObject resetChatBackground(const QJsonObject& document, const QString& chatKey)
{
    const QJsonValue stored = document.value(chatsKey);
    if (!stored.isObject()) {
        return document;
    }
    const QString key = chatKey.toUpper();
    QJsonObject chats = stored.toObject();
    const QStringList names = chats.keys();
    for (const QString& name : names) {
        if (name.toUpper() == key) {
            chats.remove(name);
        }
    }
    QJsonObject out = document;
    out.insert(chatsKey, chats);
    return out;
}

Resolved resolve(const QJsonObject& document, const QString& chatKey)
{
    Resolved out;
    const QString key = chatKey.toUpper();
    const QJsonObject chats = document.value(chatsKey).toObject();
    if (!key.isEmpty()) {
        for (auto stored = chats.constBegin(); stored != chats.constEnd(); ++stored) {
            if (stored.key().toUpper() == key && stored.value().isObject()) {
                out.chat = true;
                out.entry = read(stored.value());
                return out;
            }
        }
    }
    out.entry = read(document.value(backgroundKey));
    return out;
}

double patternAlpha(double intensity)
{
    return Spec::inkAlphaBase + Spec::inkAlphaPerIntensity * intensity;
}

QRgb withAlpha(QRgb colour, double alpha)
{
    const int byte = std::max(0, std::min(255, static_cast<int>(std::nearbyint(alpha * 255.0))));
    return qRgba(qRed(colour), qGreen(colour), qBlue(colour), byte);
}

QRgb groundOf(QRgb chatGround, double brightness)
{
    if (brightness == 0.0) {
        return chatGround;
    }
    const Air::Derive::Lch lch = Air::Derive::toOklch(chatGround);
    return Air::Derive::fromOklch(lch.l + brightness, lch.c, lch.h);
}

bool apart(const Palette& palette, const QVector<QRgb>& colours)
{
    const double least = blendsMin();
    for (const Color bubble : {Color::BubbleOwn, Color::BubbleOther}) {
        for (const QRgb colour : colours) {
            if (Air::Derive::distance(at(palette, bubble), colour) < least - slack) {
                return false;
            }
        }
    }
    return true;
}

std::array<QRgb, 2> gradientStops(const Palette& palette, double brightness)
{
    const QRgb ground = groundOf(at(palette, Color::ChatGround), brightness);
    const double lightness = Air::Derive::toOklch(ground).l;
    const Air::Derive::Lch own = Air::Derive::toOklch(at(palette, Color::BubbleOwn));
    const double hue = own.c >= 0.01 ? own.h : Air::Derive::toOklch(at(palette, Color::Accent)).h;
    double chroma = Spec::gradientChroma;
    while (chroma > slack) {
        const QRgb stop = Air::Derive::fromOklch(lightness, chroma, hue);
        if (apart(palette, {stop})) {
            return {ground, stop};
        }
        chroma = rounded(chroma - Spec::gradientChromaStep);
    }
    return {ground, ground};
}

QVector<QRgb> samples(const Palette& palette, const Entry& entry, Side side,
                      const QVector<QRgb>& photoSamples)
{
    switch (entry.kind) {
    case Kind::None:
        return {at(palette, Color::ChatGround)};
    case Kind::Solid:
        return {groundOf(entry.colour.on(side), entry.brightness)};
    case Kind::Gradient: {
        const std::array<QRgb, 2> stops = gradientStops(palette, entry.brightness);
        return {stops[0], stops[1]};
    }
    case Kind::Pattern: {
        const QRgb ground = groundOf(at(palette, Color::ChatGround), entry.brightness);
        const AirTokens::Backgrounds::PatternSpec& spec =
            Spec::patterns[static_cast<int>(entry.pattern)];
        double alpha = patternAlpha(entry.intensity);
        QVector<QRgb> out{ground};
        if (spec.kind == Spec::PatternKind::Tile) {
            // No bubble stands on a stroke alone: what it stands on is the tile's mean, the ink at its alpha times
            // the share of the tile the strokes (of the same width at every scale) and the dots cover.
            alpha *= std::min(1.0, spec.strokeCoverage / entry.scale + spec.dotCoverage);
        } else if (spec.kind == Spec::PatternKind::Blobs) {
            // A shape takes the soft share of the alpha, as the waves do, and fades linearly from its middle to its
            // edge: its mean is a third of the middle.
            alpha *= Spec::inkAlphaSoft * Spec::blobMean;
        } else {
            // Where every wave stacks, each in its soft share of the ink.
            const double soft = alpha * Spec::inkAlphaSoft;
            alpha = 1.0 - std::pow(1.0 - soft, spec.bandCount);
        }
        if (spec.kind == Spec::PatternKind::Blobs) {
            for (const Color ink : {Color::BubbleOwn, Color::MarkSeen}) {
                out.append(Air::Derive::composite(withAlpha(at(palette, ink), alpha), ground));
            }
        } else {
            out.append(Air::Derive::composite(withAlpha(at(palette, Color::Ink3), alpha), ground));
        }
        return out;
    }
    case Kind::Photo:
        break;
    }
    // A photo under the ground of the conversation at the dim of the side drawn.
    const double dim = side == Side::Light ? entry.dimLight : entry.dimDark;
    const QRgb veil = withAlpha(at(palette, Color::ChatGround), dim);
    QVector<QRgb> out;
    for (const QRgb sample : photoSamples) {
        out.append(Air::Derive::composite(veil, sample));
    }
    return out;
}

bool blends(const Palette& palette, const Entry& entry, Side side, const QVector<QRgb>& photoSamples)
{
    return !apart(palette, samples(palette, entry, side, photoSamples));
}

namespace {
/**
 * derive.fit_background over one side and derive.fit_both over several, which is the same walk: a
 * shared setting moves while the bubbles blend on any side, the brightness first, then a pattern's
 * intensity; a photo's dim moves on each side by itself. bySide says, as fit_both does, which sides
 * blended when a setting began to move.
 */
Fit fitSides(const QVector<SideOf>& sides, const Entry& entry, const QVector<QRgb>& photoSamples,
             bool bySide)
{
    Fit out;
    out.drawn = entry;
    Entry& drawn = out.drawn;
    const auto blendingOn = [&](const QVector<SideOf>& among) {
        QVector<Side> found;
        for (const SideOf& one : among) {
            if (!apart(*one.palette, samples(*one.palette, drawn, one.side, photoSamples))) {
                found.append(one.side);
            }
        }
        return found;
    };
    // Each step of a setting towards until, while the bubbles blend; what moved is said once.
    const auto move = [&](Setting setting, double& field, double step, double until,
                          const QVector<SideOf>& among) {
        const double start = field;
        const QVector<Side> began = blendingOn(among);
        double value = start;
        while (!blendingOn(among).isEmpty() && value != until) {
            value = rounded(until > value ? value + step : value - step);
            value = until > start ? std::min(value, until) : std::max(value, until);
            field = value;
        }
        if (value != start) {
            out.moved.append(Moved{setting, start, value, bySide ? began : QVector<Side>()});
        }
    };
    // The brightness first: a ground moved from chat-ground is what most often brings it to a bubble.
    const bool grounded =
        drawn.kind == Kind::Solid || drawn.kind == Kind::Gradient || drawn.kind == Kind::Pattern;
    if (grounded && drawn.brightness != 0.0) {
        move(Setting::Brightness, drawn.brightness, Spec::brightnessStep, 0.0, sides);
    }
    if (drawn.kind == Kind::Pattern) {
        move(Setting::Intensity, drawn.intensity, Spec::intensityStep, 0.0, sides);
    } else if (drawn.kind == Kind::Photo) {
        for (const SideOf& one : sides) {
            move(Setting::Dim, one.side == Side::Light ? drawn.dimLight : drawn.dimDark,
                 Spec::dimStep, Spec::dimMax, {one});
        }
    }
    for (const SideOf& one : sides) {
        if (apart(*one.palette, samples(*one.palette, drawn, one.side, photoSamples))) {
            continue;
        }
        Blend blend;
        blend.side = one.side;
        if (drawn.kind == Kind::Solid) {
            // A solid colour keeps the person's colour; its warning offers the fix of a ground seed.
            blend.hasFix = solidFix(drawn, one.side, one.seeds, &blend.fix);
        }
        out.blending.append(blend);
    }
    return out;
}
} // namespace

bool solidFix(const Entry& entry, Side side, const Air::Derive::Seeds* seeds, QRgb* fix)
{
    Air::Derive::Seeds trial = seeds ? *seeds : Air::Derive::themeSeeds(AirTokens::Theme::Air, side);
    trial.colours[static_cast<size_t>(Air::Derive::Seed::Ground)] = entry.colour.on(side);
    bool found = false;
    const QRgb fixed = Air::Derive::fix(trial, side, Air::Derive::Seed::Ground, &found);
    if (found && fix) {
        *fix = fixed;
    }
    return found;
}

Fit fit(const Palette& palette, const Entry& entry, Side side, const QVector<QRgb>& photoSamples,
        const Air::Derive::Seeds* seeds)
{
    const SideOf one{side, &palette, seeds};
    return fitSides({one}, entry, photoSamples, false);
}

Fit fitBoth(const Palette& light, const Palette& night, Side nightSide, const Entry& entry,
            const QVector<QRgb>& photoSamples, const Air::Derive::Seeds* lightSeeds,
            const Air::Derive::Seeds* nightSeeds)
{
    const SideOf day{Side::Light, &light, lightSeeds};
    const SideOf dark{nightSide, &night, nightSeeds};
    return fitSides({day, dark}, entry, photoSamples, true);
}

Carried carrySettings(const Carried& before, const Entry& shown)
{
    Carried out = before;
    if (shown.kind == Kind::Gradient || shown.kind == Kind::Pattern || shown.kind == Kind::Solid) {
        out.hasBrightness = true;
        out.brightness = shown.brightness;
    }
    if (shown.kind == Kind::Pattern) {
        out.hasIntensity = true;
        out.intensity = shown.intensity;
        out.hasScale = true;
        out.scale = shown.scale;
    }
    return out;
}

Entry tileEntry(const Carried& carried, Kind kind, Gradient gradient, Pattern pattern,
                const SolidColour* colour)
{
    Entry entry;
    if (kind != Kind::Gradient && kind != Kind::Pattern && kind != Kind::Solid) {
        return entry;
    }
    entry.kind = kind;
    entry.brightness = carried.hasBrightness ? carried.brightness : Spec::defaultBrightness;
    if (kind == Kind::Solid) {
        entry.colour = colour ? *colour : defaultSolidColour();
        return entry;
    }
    if (kind == Kind::Gradient) {
        entry.gradient = gradient;
        return entry;
    }
    entry.pattern = pattern;
    entry.intensity = carried.hasIntensity ? carried.intensity : defaultIntensityOf(pattern);
    entry.scale = carried.hasScale ? carried.scale : Spec::defaultScale;
    return entry;
}

} // namespace Wallpaper
} // namespace Air
