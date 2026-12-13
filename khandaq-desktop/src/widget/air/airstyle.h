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
#include "src/platform/systemappearance.h"
#include "src/widget/air/airtokens.h"

#include <QColor>
#include <QEasingCurve>
#include <QFont>
#include <QHash>
#include <QObject>
#include <QPair>
#include <QPixmap>
#include <QPointer>
#include <QVector>

#include <functional>

class QWidget;
class Settings;
class Style;
class WindowTicker;

/**
 * The redesign's look at run time: the token colours of the current theme, the Plex type scale, the
 * line icons and the motion rules (design/system/tokens.json through tools/gen-design-tokens.py).
 *
 * One instance for the app. It applies the theme mode from the settings (follow the system, light
 * or dark), keeps following the system while asked to, gives the whole application a palette made
 * of tokens, and emits changed() so painted widgets repaint.
 */
class AirStyle : public QObject
{
    Q_OBJECT
public:
    static AirStyle& instance();

    /**
     * Registers the bundled IBM Plex faces and makes Plex Sans, at the body size, the application
     * font. Call once, right after the QApplication exists and before any widget or font is made.
     */
    static void installFonts();
    /**
     * Makes each Plex text family fall back on the other for the glyphs it lacks (Arabic in Plex
     * Sans, Latin and Cyrillic in Plex Sans Arabic) through the font substitution table. Qt 5.13
     * and later get the same fallback from the family list font() gives each font; installFonts()
     * calls this on Qt 5.12, which has no such list. Calling it again changes nothing.
     * KHANDAQ (09.12.2026): and Noto Naskh Arabic on Plex Sans Arabic, then Plex Sans, as the
     * chain of the choice naskh goes on (tokens.json cascade.chains): it leads our own words in a
     * Sindhi interface (ownArabic), and has no Latin.
     */
    static void substituteTextFamilies();

    bool isDark() const;
    /** The system asks for less motion: only short fades, nothing slides. */
    bool reducedMotion() const;

    /** A colour of the palette in force on the side of the mode. */
    QColor color(AirTokens::Color role) const;
    /**
     * KHANDAQ (task 16, stage 2b): the palette in force, an authored theme with its dark side
     * black or not (design/DESIGN.md, "Themes on the clients"); Air until a profile's theme comes
     * in. color() reads it on the side the mode gives, and a change repaints as a mode does.
     */
    void setPalette(AirTokens::Theme theme, bool black);
    AirTokens::Theme paletteTheme() const;
    bool paletteBlack() const;
    /**
     * KHANDAQ (task 16, stage 2b, part 3): whether a person's colours are drawn: the profile's theme is "custom"
     * and no theme is previewed. paletteTheme() is then their base; color() reads the palette derived from them on
     * the side in force, once per choice and side (design/DESIGN.md, "Your colours").
     */
    bool paletteCustom() const;
    /**
     * While one lives, color() reads palette instead of the palette in force: a part of the window drawn in other
     * colours while it paints, the preview of Your colours. One at a time, on the thread of the interface.
     */
    class Drawing
    {
    public:
        explicit Drawing(const Air::Derive::Palette* palette);
        ~Drawing();
        Drawing(const Drawing&) = delete;
        Drawing& operator=(const Drawing&) = delete;

    private:
        const Air::Derive::Palette* before;
    };
    /**
     * KHANDAQ (task 16, stage 2b, part 2): an authored theme by its id in tokens.json; Air for
     * any other.
     */
    static AirTokens::Theme themeOf(const QString& id);
    /**
     * A preview of a theme in Settings > Appearance (design/DESIGN.md, "Themes on the clients"):
     * the window is drawn in it, on the side and with the black the profile has, until
     * endPreview(); nothing is written. The theme of the profile comes back with endPreview().
     */
    void preview(AirTokens::Theme theme);
    void endPreview(bool animate = true);
    bool isPreviewing() const;
    /**
     * KHANDAQ (SET-05, task 18; design/DESIGN.md, "Before a profile is open"): the app lock is up,
     * or down again. While it is up the app takes the system's appearance, the title bar of its
     * window with it on macOS, whatever mode the profile chose; down, the profile's mode again.
     */
    void setLocked(bool locked);
    /**
     * What the app asks of the system's switch of its appearance now
     * (SystemAppearance::setApplicationAppearance): the profile's mode, or the system's while the
     * lock is up or before a profile follows.
     */
    SystemAppearance::Appearance applicationAppearance() const;
    /** A colour of an authored theme: its light side, or its dark side, black when asked. */
    static QColor paletteColor(AirTokens::Theme theme, bool dark, bool black,
                               AirTokens::Color role);
    /**
     * KHANDAQ (calls stage, 26.11): a colour of the dark palette, whatever the theme. The call
     * screens are dark in both themes, so the video call stage paints with these.
     */
    static QColor darkColor(AirTokens::Color role);
    /** One of the six initials tones; the index wraps. */
    QColor tone(int index) const;
    /**
     * A role of the type scale for our own words, in Plex Sans (Plex Sans Arabic first in
     * right-to-left languages): the choice for Arabic of the interface language (ownArabic), so
     * Noto Naskh Arabic first in Sindhi.
     */
    QFont font(AirTokens::TextRole role) const;
    /**
     * KHANDAQ (09.12.2026, design/DESIGN.md "Our own words in Sindhi take Naskh"): the choice for
     * Arabic our own words take in an interface language, a locale name or a desktop code: "naskh"
     * in a language of tokens.json cascade.naskh-first (AirTokens::naskhFirstLanguages, by
     * Air::tokenLanguage), as IBM Plex Sans Arabic does not join the Sindhi kaf and noon; "plex" in
     * every other. People's words keep the person's choice (script_runs_check.own_arabic).
     */
    static QString ownArabic(const QString& language);
    /**
     * KHANDAQ (task 16, stage 4): a role for people's words in the person's choice for Arabic, "plex", "naskh" or
     * "system" (tokens.json cascade.chains); font(role) is its Plex. Before Qt 5.13 a font has no family list: the
     * first family and the substitution table decide, so Arabic stays Plex Sans Arabic there.
     */
    QFont font(AirTokens::TextRole role, const QString& arabic) const;
    /**
     * KHANDAQ (task 16, stage 4): message text at the person's settings (design/DESIGN.md, "Font
     * settings"): the body role at the message size, times the scale of the interface, never above
     * the clamp of message text (48 pixels of the screen; interfaceScale 1.0 is 100 %), and one
     * step heavier with Heavier.
     */
    QFont messageFont(double messageSize, bool heavier, double interfaceScale = 1.0,
                      const QString& latin = QStringLiteral("plex"),
                      const QString& arabic = QStringLiteral("plex")) const;
    /**
     * KHANDAQ (task 16): what the uses of the message size are drawn at: the person's message size and Heavier, and
     * the scale of the interface the clamp of message text is counted in (1.0 is 100 %).
     */
    struct MessageSize
    {
        double factor = 1.0;
        bool heavier = false;
        double interfaceScale = 1.0;

        bool operator==(const MessageSize& other) const;
        bool operator!=(const MessageSize& other) const;
    };
    /** The message size and Heavier of the profile of settings, in the scale of the interface in force. */
    static MessageSize messageSizeOf(const Settings& settings);
    /**
     * KHANDAQ (task 16): a use of the type (tokens.json "use-role", design/DESIGN.md "Type uses"), in Plex at the
     * weight it names. A use of the message size is drawn as message text is (messageFont): its role times the
     * message size, never above the clamp of message text unless the scale alone draws the role larger, one step
     * heavier with Heavier; at M it is its role. A use of the interface size is its role, which the scale of the
     * interface draws.
     */
    QFont font(AirTokens::TypeUse use, const MessageSize& size) const;
    /**
     * The line of a use drawn at size: its role's line grown with its size, Normal whatever the line spacing, which
     * is message text's alone. A minimum, as a role's line is.
     */
    int lineHeight(AirTokens::TypeUse use, const MessageSize& size) const;
    /**
     * The families of people's words for a choice for Arabic in a direction, in the order of tokens.json
     * cascade.chains (right to left is the Arabic-first order); the system's fallback comes after them.
     */
    static QStringList wordFamilies(const QString& arabic, Qt::LayoutDirection direction);
    /**
     * KHANDAQ (task 16, stage 4): the families of people's words for the choices for Latin ("plex"
     * or "system") and for Arabic. With the system's face for Latin, the system's interface face
     * first (interfaceFamily), then those of the choice for Arabic (tokens.json cascade
     * latin-system), in every direction.
     */
    static QStringList wordFamilies(const QString& latin, const QString& arabic,
                                    Qt::LayoutDirection direction);
    /**
     * The families an Arabic run of people's words takes with the system's face for Latin: the
     * interface face of a desktop may draw Arabic itself (Segoe UI, DejaVu Sans), so the runs of
     * Arabic script are given the faces of the choice for Arabic (design/DESIGN.md, "Appearance").
     * Empty for the system's Arabic, and with Plex for Latin, whose chains need no runs.
     *
     * KHANDAQ (task 16, hand pass 08.12.2026): where a font carries no list of families (listed
     * false: Qt before 5.13, which the Windows builds use), a font is its one family and the
     * substitution table, which knows Plex Sans and Plex Sans Arabic only (substituteTextFamilies),
     * so with Plex for Latin the runs take the choice for Arabic too: Naskh, then Plex Sans Arabic;
     * the interface face for the system's Arabic; nothing for Plex, which the table gives.
     */
    static QStringList arabicRunFamilies(const QString& latin, const QString& arabic,
                                         bool listed = fontsListFamilies);
    /** A QFont carries a list of families (QFont::setFamilies): Qt 5.13 and later. */
    static constexpr bool fontsListFamilies = QT_VERSION >= QT_VERSION_CHECK(5, 13, 0);
    /**
     * KHANDAQ (task 16, hand pass 08.12.2026): the one family a font of people's words is given
     * where fonts carry no list of families (see arabicRunFamilies): the first of families but
     * Naskh, which has no Latin and is in no substitution, so it never leads; the runs of Arabic
     * script take it.
     */
    static QString soleFamily(const QStringList& families);
    /**
     * The runs of Arabic script in text, as [start, length): its letters with the marks and the
     * joiners that follow them, and the spaces between two words of it.
     */
    static QVector<QPair<int, int>> arabicRuns(const QString& text);
    /** The system's interface face; the tests stand in for it (setInterfaceFamily). */
    static QString interfaceFamily();
    /** An interface face in place of the system's, for the tests; empty gives the system's back. */
    static void setInterfaceFamily(const QString& family);
    int lineHeight(AirTokens::TextRole role) const;
    /** A line icon of the set, stroked in color, size by size device-independent pixels. */
    QPixmap icon(const QString& name, const QColor& color, int size, qreal devicePixelRatio) const;

    /** A duration from the motion scale, capped when the system asks for less motion. */
    int duration(int milliseconds) const;
    QEasingCurve easeOut() const;
    QEasingCurve easeStandard() const;

    /**
     * Applies the theme mode from the settings and keeps it applied: when the setting changes and,
     * while it follows the system, when the system appearance changes. window is cross-faded
     * between the two themes.
     */
    void follow(Settings& settings, Style& style, QWidget* window);

    /**
     * Asks every Air widget to restyle and repaint. The legacy theme code clears the style sheets
     * of the whole window when it reloads (Widget::reloadTheme), and calls this afterwards.
     */
    void refresh();

    /**
     * Runs change under a cross-fade of the window, as a new theme is put on: a new language
     * rebuilds the interface so (DESIGN.md, "Settings on the phone"). Without a window on screen
     * change just runs.
     */
    void changeUnderCrossFade(const std::function<void()>& change);

signals:
    void changed();

private:
    AirStyle();
    void apply(bool animate);
    /** Whether the app lock is up (setLocked). */
    bool lockUp = false;
    void applyApplicationPalette();
    /** The palette the old screens read (Style), from the palette in force. */
    void applyOldScreens();
    void crossFade(const QPixmap& before);
    void pollSystem();

    /** The palette of a person's colours for the side in force, derived once per choice and side. */
    const Air::Derive::Palette* deriveCustom();

    bool dark = false;
    AirTokens::Theme theme = AirTokens::Theme::Air;
    bool blackSide = false;
    /** The person's colours of the profile, drawn while custom is true and nothing is previewed. */
    bool custom = false;
    Air::Derive::Colours customLight = Air::Derive::Colours();
    Air::Derive::Colours customDark = Air::Derive::Colours();
    /**
     * The palettes derived from them, by side (light, dark, black), each for the base and colours
     * it was made of: made when a side is first drawn after a choice, never per draw.
     */
    struct Derived
    {
        bool made = false;
        AirTokens::Theme base = AirTokens::Theme::Air;
        Air::Derive::Colours colours = Air::Derive::Colours();
        Air::Derive::Palette palette = Air::Derive::Palette();
    };
    Derived derived[AirTokens::sideCount];
    /** The person's palette color() reads, or none while an authored theme is drawn. */
    const Air::Derive::Palette* customInForce = nullptr;
    /** The palette color() reads while a Drawing lives. */
    const Air::Derive::Palette* drawing = nullptr;
    /** The theme previewed in Settings > Appearance, drawn while previewing is true. */
    bool previewing = false;
    AirTokens::Theme previewed = AirTokens::Theme::Air;
    bool reduced = false;
    bool applied = false;
    /** The choice for Arabic of our own words in the interface language in force (ownArabic). */
    QString ownWords = QStringLiteral("plex");
    /** The settings followed: the window of a session, or a test's own, which may go first. */
    QPointer<Settings> settings;
    QPointer<Style> style;
    /** What tells AirStyle of a new mode, theme or black in the settings followed. */
    QVector<QMetaObject::Connection> following;
    QPointer<QWidget> window;
    WindowTicker* poll = nullptr;
    mutable QHash<QString, QPixmap> iconCache;
};
