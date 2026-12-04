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

#include "src/model/air/airtypescale.h"

#include <QByteArray>
#include <QJsonObject>
#include <QString>

/**
 * KHANDAQ (task 16): the appearance of a profile as one versioned object (design/DESIGN.md, "One
 * appearance document"), kept in the profile's own settings file. Stage 2 starts it with what the
 * desktop has today: the mode and the density of the chat list.
 *
 * Keys this client does not know are kept as they are, so what a newer client writes survives this
 * one. A value this client does not know reads as the default and stays stored until the person
 * chooses another value, for the same reason: a setter writes only what reads differently.
 */
class AppearanceDocument
{
public:
    enum class Mode
    {
        System,
        Light,
        Dark
    };

    enum class Density
    {
        Regular,
        Compact
    };
    using Spacing = Air::TypeScale::Spacing;
    /**
     * KHANDAQ (task 16, stage 4): the text settings, `type` of the document (design/DESIGN.md,
     * "Font settings"): the message size as a factor, Heavier and the line spacing. The defaults
     * are what the desktop drew before them.
     */
    struct Text
    {
        double messageSize = 1.0;
        bool heavier = false;
        Spacing spacing = Spacing::Normal;
        /** The face of Latin and Cyrillic of people's words, `type.families.latin`. */
        QString latin = QStringLiteral("plex");
        /** The face of Arabic in people's words, `type.families.arabic`: plex, naskh or system. */
        QString arabic = QStringLiteral("plex");
        bool operator==(const Text& other) const;
        bool operator!=(const Text& other) const;
    };

    /** A new document, of this format and version, with no value chosen. */
    AppearanceDocument();

    /**
     * @brief Reads a stored document.
     * @return False, with this document as it was, when the text holds no object of this format.
     */
    bool read(const QByteArray& json);
    QByteArray toJson() const;

    /** The mode: the system's when none is stored or one is not known here. */
    Mode mode() const;
    void setMode(Mode mode);

    /**
     * The density of the chat list: missing when none is stored (what the client drew before the
     * choice), Compact, the default, for one not known here.
     */
    Density density(Density missing) const;
    void setDensity(Density density);
    /** Whether the document holds a message size: one written before stage 4 does not. */
    bool hasMessageSize() const;
    /**
     * The text settings: a size is taken as the fine slider takes a number (Air::TypeScale::size);
     * a weight or a spacing not known here reads as the default.
     */
    Text text() const;
    /** Writes what reads differently; the other keys of `type` stay as a newer client wrote. */
    void setText(const Text& text);

private:
    QJsonObject object;
};
