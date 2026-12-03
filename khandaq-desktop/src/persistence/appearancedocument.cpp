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

namespace {
const QLatin1String formatKey{"format"};
const QLatin1String formatName{"khandaq-appearance"};
const QLatin1String versionKey{"version"};
const int version = 1;
const QLatin1String modeKey{"mode"};
const QLatin1String densityKey{"density"};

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
