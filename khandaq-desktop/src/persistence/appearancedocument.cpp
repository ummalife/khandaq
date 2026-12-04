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
