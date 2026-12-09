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

#include "appearancedocument.h"

#include "src/model/air/airexchange.h"
#include "src/widget/air/airtokens.h"

#include <QJsonDocument>
#include <QJsonValue>
#include <QLatin1String>
#include <QString>
#include <QStringList>

namespace {
const QLatin1String formatKey{"format"};
const QLatin1String formatName{"khandaq-appearance"};
const QLatin1String versionKey{"version"};
const int version = 1;
const QLatin1String modeKey{"mode"};
const QLatin1String densityKey{"density"};
const QLatin1String typeKey{"type"};
const QLatin1String messageKey{"message"};
const QLatin1String weightKey{"weight"};
const QLatin1String spacingKey{"spacing"};
const QLatin1String familiesKey{"families"};
const QLatin1String latinKey{"latin"};
const QLatin1String arabicKey{"arabic"};
const QLatin1String themeKey{"theme"};
const QLatin1String blackKey{"black"};
const QLatin1String customKey{"custom"};
const QLatin1String baseKey{"base"};
const QLatin1String lightKey{"light"};
const QLatin1String darkKey{"dark"};
const QLatin1String backgroundKey{"background"};
const QLatin1String chatsKey{"chats"};
/**
 * Every key of the document this version reads: Restore leaves only the others (design/DESIGN.md,
 * "Themes on the clients").
 */
const char* const knownKeys[] = {"format", "version",    "mode",  "theme",   "black",
                                 "custom", "background", "chats", "density", "type"};
const QLatin1String customTheme{"custom"};
/** The colours a person may set in "Your colours" (design/DESIGN.md, "Themes on tokens"). */
const char* const customSeeds[] = {"accent", "bubble-own", "bubble-other", "ground"};

/** An authored theme of the tokens, or Air for anything else. */
QString authoredOrAir(const QJsonValue& value)
{
    const QString stored = value.toString();
    for (const char* const id : AirTokens::themeIds) {
        if (stored == QLatin1String(id)) {
            return stored;
        }
    }
    return QStringLiteral("air");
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

/** A face of `families` known here, or Plex. */
QString faceOf(const QJsonObject& families, const QLatin1String& key, const QStringList& known)
{
    const QString stored = families.value(key).toString();
    return known.contains(stored) ? stored : QStringLiteral("plex");
}

QString spacingName(AppearanceDocument::Spacing spacing)
{
    switch (spacing) {
    case AppearanceDocument::Spacing::Compact:
        return QStringLiteral("compact");
    case AppearanceDocument::Spacing::Relaxed:
        return QStringLiteral("relaxed");
    case AppearanceDocument::Spacing::Normal:
        break;
    }
    return QStringLiteral("normal");
}

QString modeName(AppearanceDocument::Mode mode)
{
    switch (mode) {
    case AppearanceDocument::Mode::Light:
        return QStringLiteral("light");
    case AppearanceDocument::Mode::Dark:
        return QStringLiteral("dark");
    case AppearanceDocument::Mode::System:
        break;
    }
    return QStringLiteral("system");
}

QString densityName(AppearanceDocument::Density density)
{
    return density == AppearanceDocument::Density::Regular ? QStringLiteral("regular")
                                                           : QStringLiteral("compact");
}
} // namespace

AppearanceDocument::AppearanceDocument()
{
    object.insert(formatKey, formatName);
    object.insert(versionKey, version);
}

bool AppearanceDocument::read(const QByteArray& json)
{
    const QJsonDocument document = QJsonDocument::fromJson(json);
    if (!document.isObject() || document.object().value(formatKey).toString() != formatName) {
        return false;
    }
    object = document.object();
    return true;
}

QByteArray AppearanceDocument::toJson() const
{
    return QJsonDocument(object).toJson(QJsonDocument::Compact);
}

AppearanceDocument::Mode AppearanceDocument::mode() const
{
    const QString stored = object.value(modeKey).toString();
    if (stored == modeName(Mode::Light)) {
        return Mode::Light;
    }
    if (stored == modeName(Mode::Dark)) {
        return Mode::Dark;
    }
    return Mode::System;
}

void AppearanceDocument::setMode(Mode mode)
{
    // A mode this client reads as another stays as it is until the person picks another one.
    if (!object.contains(modeKey) || this->mode() != mode) {
        object.insert(modeKey, modeName(mode));
    }
}

AppearanceDocument::Density AppearanceDocument::density(Density missing) const
{
    if (!object.contains(densityKey)) {
        return missing;
    }
    return object.value(densityKey).toString() == densityName(Density::Regular) ? Density::Regular
                                                                                : Density::Compact;
}

void AppearanceDocument::setDensity(Density density)
{
    if (!object.contains(densityKey) || this->density(density) != density) {
        object.insert(densityKey, densityName(density));
    }
}

bool AppearanceDocument::Text::operator==(const Text& other) const
{
    return messageSize == other.messageSize && heavier == other.heavier && spacing == other.spacing
           && latin == other.latin && arabic == other.arabic;
}

bool AppearanceDocument::Text::operator!=(const Text& other) const
{
    return !(*this == other);
}

bool AppearanceDocument::hasMessageSize() const
{
    return object.value(typeKey).toObject().value(messageKey).isDouble();
}

AppearanceDocument::Text AppearanceDocument::text() const
{
    const QJsonObject type = object.value(typeKey).toObject();
    Text text;
    if (type.value(messageKey).isDouble()) {
        text.messageSize =
            Air::TypeScale::size(type.value(messageKey).toDouble(), Air::TypeScale::Kind::Message);
    }
    text.heavier = type.value(weightKey).toString() == QLatin1String("heavier");
    const QString spacing = type.value(spacingKey).toString();
    for (const Spacing known : {Spacing::Compact, Spacing::Relaxed}) {
        if (spacing == spacingName(known)) {
            text.spacing = known;
        }
    }
    const QJsonObject families = type.value(familiesKey).toObject();
    text.latin = faceOf(families, latinKey, {QStringLiteral("plex"), QStringLiteral("system")});
    text.arabic = faceOf(
        families, arabicKey,
        {QStringLiteral("plex"), QStringLiteral("naskh"), QStringLiteral("system")});
    return text;
}

void AppearanceDocument::setText(const Text& text)
{
    QJsonObject type = object.value(typeKey).toObject();
    const Text now = this->text();
    if (!type.contains(messageKey) || now.messageSize != text.messageSize) {
        type.insert(messageKey, text.messageSize);
    }
    if (!type.contains(weightKey) || now.heavier != text.heavier) {
        type.insert(weightKey,
                    text.heavier ? QStringLiteral("heavier") : QStringLiteral("regular"));
    }
    if (!type.contains(spacingKey) || now.spacing != text.spacing) {
        type.insert(spacingKey, spacingName(text.spacing));
    }
    // The faces per script keep what else the families of a newer client hold.
    QJsonObject families = type.value(familiesKey).toObject();
    if (!families.contains(latinKey) || now.latin != text.latin) {
        families.insert(latinKey, text.latin);
    }
    if (!families.contains(arabicKey) || now.arabic != text.arabic) {
        families.insert(arabicKey, text.arabic);
    }
    type.insert(familiesKey, families);
    object.insert(typeKey, type);
}

bool AppearanceDocument::Theme::operator==(const Theme& other) const
{
    return theme == other.theme && base == other.base && variant == other.variant
           && hasCustom == other.hasCustom && custom == other.custom;
}

bool AppearanceDocument::Theme::operator!=(const Theme& other) const
{
    return !(*this == other);
}

AppearanceDocument::Theme AppearanceDocument::theme(bool systemDark) const
{
    const Mode stored = mode();
    const bool dark = stored == Mode::System ? systemDark : stored == Mode::Dark;
    const QJsonValue black = object.value(blackKey);
    Theme out;
    out.variant = !dark ? QStringLiteral("light")
                  : black.isBool() && black.toBool() ? QStringLiteral("black")
                                                     : QStringLiteral("dark");
    if (object.value(themeKey).toString() != QLatin1String("custom")) {
        out.theme = authoredOrAir(object.value(themeKey));
        out.base = out.theme;
        return out;
    }
    const QJsonObject custom = object.value(customKey).toObject();
    out.theme = QStringLiteral("custom");
    out.base = authoredOrAir(custom.value(baseKey));
    out.hasCustom = true;
    // The seeds of the side drawn, the black side taking the dark ones.
    const bool light = out.variant == QLatin1String("light");
    const QJsonValue side = custom.value(light ? QLatin1String("light") : QLatin1String("dark"));
    const QJsonObject seeds = side.isObject() ? side.toObject() : custom;
    for (const char* const seed : customSeeds) {
        const QJsonValue value = seeds.value(QLatin1String(seed));
        if (value.isString() && isColour(value.toString())) {
            out.custom.insert(QLatin1String(seed), value.toString().toLower());
        }
    }
    return out;
}

QString AppearanceDocument::themeChoice() const
{
    const QJsonValue stored = object.value(themeKey);
    return stored.toString() == customTheme ? QString(customTheme) : authoredOrAir(stored);
}

void AppearanceDocument::setTheme(const QString& theme)
{
    const QString chosen =
        theme == customTheme ? QString(customTheme) : authoredOrAir(QJsonValue(theme));
    if (!object.contains(themeKey) || themeChoice() != chosen) {
        object.insert(themeKey, chosen);
    }
}

bool AppearanceDocument::black() const
{
    const QJsonValue stored = object.value(blackKey);
    return stored.isBool() && stored.toBool();
}

void AppearanceDocument::setBlack(bool black)
{
    if (!object.contains(blackKey) || this->black() != black) {
        object.insert(blackKey, black);
    }
}

bool AppearanceDocument::Colours::operator==(const Colours& other) const
{
    return base == other.base && light == other.light && dark == other.dark;
}

bool AppearanceDocument::Colours::operator!=(const Colours& other) const
{
    return !(*this == other);
}

AppearanceDocument::Colours AppearanceDocument::colours() const
{
    const QJsonObject custom = object.value(customKey).toObject();
    Colours out;
    out.base = authoredOrAir(custom.value(baseKey));
    for (const bool light : {true, false}) {
        const QJsonValue side = custom.value(light ? lightKey : darkKey);
        const QJsonObject seeds = side.isObject() ? side.toObject() : custom;
        QMap<QString, QString>& into = light ? out.light : out.dark;
        for (const char* const seed : customSeeds) {
            const QJsonValue value = seeds.value(QLatin1String(seed));
            if (value.isString() && isColour(value.toString())) {
                into.insert(QLatin1String(seed), value.toString().toLower());
            }
        }
    }
    return out;
}

void AppearanceDocument::setColours(const Colours& colours)
{
    QJsonObject custom = object.value(customKey).toObject();
    // The seeds at the top held for both sides; both sides are written now.
    for (const char* const seed : customSeeds) {
        custom.remove(QLatin1String(seed));
    }
    custom.insert(baseKey, authoredOrAir(QJsonValue(colours.base)));
    for (const bool light : {true, false}) {
        const QLatin1String key = light ? lightKey : darkKey;
        QJsonObject side = custom.value(key).toObject();
        const QMap<QString, QString>& chosen = light ? colours.light : colours.dark;
        for (const char* const seed : customSeeds) {
            const QString value = chosen.value(QLatin1String(seed));
            if (isColour(value)) {
                side.insert(QLatin1String(seed), value.toLower());
            } else {
                side.remove(QLatin1String(seed));
            }
        }
        custom.insert(key, side);
    }
    object.insert(customKey, custom);
    object.insert(themeKey, QString(customTheme));
}

Air::Wallpaper::Entry AppearanceDocument::background() const
{
    return Air::Wallpaper::read(object.value(backgroundKey));
}

void AppearanceDocument::setBackground(const Air::Wallpaper::Entry& background)
{
    if (object.contains(backgroundKey) && this->background() == background) {
        return;
    }
    object = Air::Wallpaper::writeBackground(object, background);
}

Air::Wallpaper::Resolved AppearanceDocument::resolveBackground(const QString& chatKey) const
{
    return Air::Wallpaper::resolve(object, chatKey);
}

void AppearanceDocument::setChatBackground(const QString& chatKey,
                                           const Air::Wallpaper::Entry& background)
{
    object = Air::Wallpaper::writeChatBackground(object, chatKey, background);
}

bool AppearanceDocument::resetChatBackground(const QString& chatKey)
{
    const QJsonObject reset = Air::Wallpaper::resetChatBackground(object, chatKey);
    if (reset == object) {
        return false;
    }
    object = reset;
    return true;
}

QJsonValue AppearanceDocument::chatBackgrounds() const
{
    return object.value(chatsKey);
}

QJsonObject AppearanceDocument::json() const
{
    return object;
}

bool AppearanceDocument::applyLook(const QJsonObject& look, const QString& photoId, const QJsonArray& samples)
{
    QJsonObject written;
    if (!Air::Exchange::applyLook(object, Air::Exchange::withoutInterface(look), photoId, samples, &written)) {
        return false;
    }
    object = written;
    return true;
}

AppearanceDocument AppearanceDocument::restored() const
{
    AppearanceDocument fresh;
    for (auto stored = object.constBegin(); stored != object.constEnd(); ++stored) {
        bool known = false;
        for (const char* const key : knownKeys) {
            known = known || stored.key() == QLatin1String(key);
        }
        if (!known) {
            fresh.object.insert(stored.key(), stored.value());
        }
    }
    return fresh;
}
