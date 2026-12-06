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

#include "src/model/air/airwallpaper.h"
#include "src/widget/air/airwallpaperlayer.h"

#include <QAbstractButton>
#include <QColor>
#include <QImage>
#include <QVector>
#include <QWidget>

#include <functional>
#include <vector>

class AirButton;
class AirColourGroup;
class AirTextPreview;
class QLabel;
class QScrollArea;
class QSlider;
class QVBoxLayout;
class Settings;

/**
 * KHANDAQ (task 16, stage 3): a tile of Chat wallpaper (design/DESIGN.md, "Chat backgrounds", "Settings"): the
 * wallpaper drawn as it will be on the side in force, theme-card by theme-card-height and round as a theme card,
 * its name under it; the one chosen has the ring of the cards and is checked for a screen reader.
 */
class AirWallpaperTile : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirWallpaperTile(const QString& id, QWidget* parent = nullptr);

    /** none, gradient, radial, the id of a pattern, or solid (a chat's screen only). */
    QString id() const;
    void setLook(const AirWallpaper::Look& look);
    const AirWallpaper::Look& look() const;
    void setMarked(bool marked);
    bool isMarked() const;

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    void nextCheckState() override;

private:
    QString tileId;
    AirWallpaper::Look shown;
    /** The wallpaper drawn once per look and screen scale, as a conversation draws it. */
    QImage drawn;
    qreal drawnRatio = 0.0;
    bool drawnStale = true;
};

/**
 * Chat wallpaper (design/DESIGN.md, "Chat backgrounds"), a page of Settings in place of Appearance:
 * Back, the preview of the text settings over the wallpaper chosen on the side in force, the lines
 * of what the fit moved with Set back and the warnings, the tiles (None, Gradient, Radial, the nine
 * patterns), the settings of the one chosen, and the bar of Apply and Cancel from the first change
 * on. Nothing is written until Apply. Each choice is fitted on the light side and on the night side
 * in force at once (Air::Wallpaper::fitBoth); what the page shows is what Apply writes. Opening
 * fits nothing.
 *
 * KHANDAQ (task 16, stage 3, part 2): the same page for one chat (setChat, "A wallpaper for one
 * chat, in detail"), over the chat's form: titled with the chat's name, opening on what the chat
 * draws, Solid colour after the patterns with the ground swatches of Your colours, Other colour and
 * Brightness, a warning with Fix for each side a solid colour blends on, and Reset for this chat at
 * the bottom while the chat has its own entry. Apply writes the chat's entry.
 */
class AirWallpaperPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirWallpaperPage(Settings& settings, QWidget* parent = nullptr);
    ~AirWallpaperPage() override;

    /**
     * The name of a wallpaper, the value of the row Chat wallpaper: None, Gradient, Radial, a pattern's name, Solid
     * colour (an entry a newer version wrote); a photo is None, as this part draws it.
     */
    static QString nameOf(const Air::Wallpaper::Entry& entry);

    /**
     * The value of a chat's row in its dossier: the chat's own wallpaper by the names of the row of
     * Appearance, else Same as all chats.
     */
    static QString chatValueOf(const Air::Wallpaper::Resolved& resolved);

    /**
     * Makes this the page of one chat, the person's public key or the group's chat id, titled with
     * its name, and opens it on what the chat draws.
     */
    void setChat(const QString& chatKey, const QString& chatName);
    /** The chat whose wallpaper the page chooses; empty on the page of every chat. */
    QString chat() const;
    /** Starts from the wallpaper stored, shown as it is written: the chat's, on a chat's page. */
    void open();
    /** Cancel: what the page opened with, the bar gone; nothing is written. */
    void cancel();
    /** Apply: the wallpaper shown is written. */
    void apply();
    /** Set back: the person's values of the last choice, which the fit had moved, and the warnings. */
    void setBack();
    /**
     * Reset for this chat: the chat's entry goes at once, without a question; the page stays and
     * shows the wallpaper of every chat, the bar gone.
     */
    void resetChat();
    bool hasChanges() const;
    /** What the preview draws and Apply writes. */
    Air::Wallpaper::Entry shown() const;
    /** What the person chose last, before the fit. */
    Air::Wallpaper::Entry chosen() const;
    /** The tile of an id (none, gradient, radial, a pattern's), for a choice and the tests. */
    AirWallpaperTile* tile(const QString& id) const;
    /** The lines of what the fit moved, then the warnings, in their order. */
    QStringList noticeLines() const;
    /** The side the preview shows: false light, true the night side in force. */
    bool showsDark() const;

    void retranslate();
    void setMargins(const QMargins& margins);

    /**
     * Other colour of a solid colour asks for a colour here: the system's picker without alpha, as
     * under Your colours (QColorDialog); the tests stand in. An invalid colour is no choice.
     */
    std::function<QColor(const QColor& initial, QWidget* parent)> pickColour;

signals:
    /** Back: the page goes back to Appearance, or a chat's to where it was opened from. */
    void backRequested();

protected:
    /** A chat's page stands on the ground of Settings over the conversation. */
    void paintEvent(QPaintEvent* event) override;
    void showEvent(QShowEvent* event) override;
    /** A chat's page hidden (another chat, the window hidden) puts back what it opened with. */
    void hideEvent(QHideEvent* event) override;
    /** Esc on a chat's page is Back. */
    void keyPressEvent(QKeyEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    enum class Slider
    {
        Intensity,
        Scale,
        Brightness
    };

    void build();
    void restyle();
    /** The entry a tile gives, with the settings carried from the tiles before it. */
    Air::Wallpaper::Entry entryOf(const QString& id) const;
    /** A choice: the tile or the slider says it, the fit runs on both sides. */
    void choose(const Air::Wallpaper::Entry& entry);
    /** A swatch of the ground: its light and dark colours, for both sides. */
    void pickSwatch(int index);
    /** Other colour: the system's picker, for the side in force only. */
    void pickOther();
    /** Fix of a side a solid colour blends on: that side takes the fix of fit_both. */
    void fixSide(AirTokens::Side side);
    /** The side in force, the light one or the night one. */
    AirTokens::Side sideInForce() const;
    /** A slider moved: while it is held the preview follows it, the fit runs when it is let go. */
    void slid(Slider which, bool held);
    void carry(const Air::Wallpaper::Entry& entry);
    /** The palette the profile draws on a side: its theme, or the person's colours over their base. */
    Air::Derive::Palette paletteOf(AirTokens::Side side) const;
    /** The seeds that palette is derived from, for the fix of a solid colour. */
    Air::Derive::Seeds seedsOf(AirTokens::Side side) const;
    AirTokens::Side nightSide() const;
    /** The palettes of the light side and of the night side in force, found again when the palette changes. */
    void refreshPalettes();
    const Air::Derive::Palette& paletteFor(AirTokens::Side side) const;
    /** The page as the choice says. */
    void showState();
    void showNotices();
    QString valueText(Slider which, double value) const;
    QString movedText(const Air::Wallpaper::Moved& moved) const;

    Settings& settings;
    Air::Wallpaper::Entry opened;
    Air::Wallpaper::Entry person;
    Air::Wallpaper::Fit fitted;
    /** Set back, or nothing chosen since the page opened: the person's values are shown as they are. */
    bool heldBack = true;
    /** The sides the wallpaper shown blends on, light first. */
    QVector<AirTokens::Side> blendingSides;
    Air::Wallpaper::Carried carried;
    Air::Derive::Palette dayPalette = Air::Derive::Palette();
    Air::Derive::Palette nightPalette = Air::Derive::Palette();
    Air::Derive::Seeds daySeeds;
    Air::Derive::Seeds nightSeeds;
    AirTokens::Side night = AirTokens::Side::Dark;
    /** The sides a solid colour shown blends on, with the fix of each where there is one, light first. */
    QVector<Air::Wallpaper::Blend> solidBlends;

    /** A chat's page: its key and name; empty on the page of every chat. */
    QString chatKey;
    QString chatName;
    /** The chat has an entry of its own, stored: Reset for this chat shows. */
    bool ownEntry = false;
    /** The colour the Solid colour tile shows: the chat's own, or the one chosen on the page. */
    bool hasSolidColour = false;
    Air::Wallpaper::SolidColour solidColour;

    QScrollArea* scroller = nullptr;
    QVBoxLayout* column = nullptr;
    AirButton* back = nullptr;
    QLabel* title = nullptr;
    AirTextPreview* preview = nullptr;
    QWidget* notices = nullptr;
    QVBoxLayout* noticeRows = nullptr;
    QWidget* tileFlow = nullptr;
    std::vector<AirWallpaperTile*> tiles;
    QWidget* settingRows = nullptr;
    /** A solid colour's ground swatches and Other colour, over its Brightness. */
    AirColourGroup* solidGroup = nullptr;
    std::vector<QWidget*> sliderRows;
    std::vector<QLabel*> sliderTitles;
    std::vector<QLabel*> sliderValues;
    std::vector<QSlider*> sliders;
    AirButton* resetButton = nullptr;
    QWidget* bar = nullptr;
    AirButton* cancelButton = nullptr;
    AirButton* applyButton = nullptr;
};
