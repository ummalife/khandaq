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
#include "src/model/air/airwallpaper.h"

#include <QByteArray>
#include <QJsonArray>
#include <QJsonObject>
#include <QJsonValue>
#include <QMap>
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

    /**
     * KHANDAQ (task 16, stage 2b): what the screens of a profile are drawn in (design/DESIGN.md,
     * "Themes on the clients"; the reference is derive.resolve, its vectors "documents").
     */
    struct Theme
    {
        /** An authored theme (AirTokens::themeIds), or "custom" for the person's colours. */
        QString theme;
        /** The authored theme whose palette is drawn; the person's colours lie on top of it. */
        QString base;
        /** light, dark or black. */
        QString variant;
        /** Whether the person's colours are drawn: theme is "custom". */
        bool hasCustom = false;
        /** The person's colours of that side by seed, #rrggbb in lower case. */
        QMap<QString, QString> custom;
        bool operator==(const Theme& other) const;
        bool operator!=(const Theme& other) const;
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
    /**
     * The theme, its side for the system light or dark, and the person's colours, read as every
     * stored value: a theme not known reads as Air, black only when it is true, a colour only as
     * #rrggbb; the black side takes the dark seeds, seeds at the top of `custom` hold for both
     * sides.
     */
    Theme theme(bool systemDark) const;
    /**
     * KHANDAQ (task 16, stage 2b, part 2): the theme chosen, as stored: an authored theme
     * (AirTokens::themeIds) or "custom"; Air for anything else.
     */
    QString themeChoice() const;
    /**
     * Writes an authored theme, or "custom", when it reads differently from what is stored; any
     * other name is Air. `custom` stays as it was, so "Your colours" finds the colours again.
     */
    void setTheme(const QString& theme);
    /** Black background in the dark theme: only a stored true turns it on. */
    bool black() const;
    void setBlack(bool black);

    /**
     * KHANDAQ (task 16, stage 2b, part 3): a person's colours, `custom` of the document
     * (design/DESIGN.md, "Your colours"): the authored theme they lie on and the seeds of each side
     * by name (accent, bubble-own, bubble-other, ground), #rrggbb in lower case.
     */
    struct Colours
    {
        QString base = QStringLiteral("air");
        QMap<QString, QString> light;
        QMap<QString, QString> dark;
        bool operator==(const Colours& other) const;
        bool operator!=(const Colours& other) const;
    };
    /**
     * The colours as stored, whatever the theme, read as theme() reads them: a base not known is Air, a seed only
     * as #rrggbb, seeds at the top of `custom` hold for a side that has none of its own.
     */
    Colours colours() const;
    /**
     * Apply in Your colours: `theme` becomes custom and `custom` {"base", "light", "dark"}, with
     * only the seeds chosen and both sides always present, no seeds at the top; what else `custom`
     * and its sides hold that is no seed stays as a newer version wrote it.
     */
    void setColours(const Colours& colours);
    /**
     * KHANDAQ (task 16, stage 3): the wallpaper of every chat, `background` of the document, read
     * as derive.read_background reads it (design/DESIGN.md, "Chat backgrounds").
     */
    Air::Wallpaper::Entry background() const;
    /**
     * Apply in Chat wallpaper: `background` with the fields of its kind only, when it reads differently; the known
     * fields of another kind go, the keys of the entry this version does not know stay.
     */
    void setBackground(const Air::Wallpaper::Entry& background);
    /**
     * The wallpaper under a chat (derive.resolve_background): its own entry in `chats` (its key in any case), else
     * `background`.
     */
    Air::Wallpaper::Resolved resolveBackground(const QString& chatKey) const;
    /**
     * KHANDAQ (task 16, stage 3, part 2): Apply on a chat's screen (derive.write_chat_background): the chat's entry
     * under its key in upper case, the fields of its kind and its unknown keys kept, every other spelling gone.
     */
    void setChatBackground(const QString& chatKey, const Air::Wallpaper::Entry& background);
    /**
     * Reset for this chat, and a chat that goes (derive.reset_chat_background): every spelling of its key leaves
     * `chats`. False when the document held none.
     */
    bool resetChatBackground(const QString& chatKey);
    /** `chats` as stored: the wallpapers of single chats, for telling a change. */
    QJsonValue chatBackgrounds() const;
    /**
     * KHANDAQ (task 16, stage 3, part 3): the document as stored, for what a conversation draws of a photo
     * (derive.drawn_background) and the photos the sweep keeps (derive.photos_to_delete).
     */
    QJsonObject json() const;
    /**
     * KHANDAQ (task 16, stage 5): Apply of an imported look (design/DESIGN.md, "Export and import, in detail";
     * exchange.apply_look): the look replaces the document's as a whole; `chats`, the keys this version does not know,
     * the density where the look has none and the wallpaper of every chat where its photo did not travel stay. A
     * photo that travelled is written under photoId with its samples. The interface size of the computer stays in
     * khandaq.ini: the look's `type.interface` is never written here. False, with the document as it was, for a photo
     * that travelled without an id.
     */
    bool applyLook(const QJsonObject& look, const QString& photoId, const QJsonArray& samples);
    /**
     * Restore default appearance (design/DESIGN.md, "Themes on the clients"): a new document, as
     * a new profile starts with, holding every key at the top of this one that this version does
     * not know, as it was. What this version knows (the mode, the theme, black, the colours, the
     * backgrounds, the density and the type) is gone.
     */
    AppearanceDocument restored() const;

private:
    QJsonObject object;
};
