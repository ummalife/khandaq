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

#include <QByteArray>
#include <QJsonObject>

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

private:
    QJsonObject object;
};
