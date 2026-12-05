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
#include <QImage>
#include <QVector>
#include <QWidget>

#include <vector>

class AirButton;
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

    /** none, gradient, radial, or the id of a pattern. */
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

    /** Starts from the wallpaper stored, shown as it is written. */
    void open();
    /** Cancel: what the page opened with, the bar gone; nothing is written. */
    void cancel();
    /** Apply: the wallpaper shown is written. */
    void apply();
    /** Set back: the person's values of the last choice, which the fit had moved, and the warnings. */
    void setBack();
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

signals:
    /** Back: the page goes back to Appearance. */
    void backRequested();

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
    /** A slider moved: while it is held the preview follows it, the fit runs when it is let go. */
    void slid(Slider which, bool held);
    void carry(const Air::Wallpaper::Entry& entry);
    /** The palette the profile draws on a side: its theme, or the person's colours over their base. */
    Air::Derive::Palette paletteOf(AirTokens::Side side) const;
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
    AirTokens::Side night = AirTokens::Side::Dark;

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
    std::vector<QWidget*> sliderRows;
    std::vector<QLabel*> sliderTitles;
    std::vector<QLabel*> sliderValues;
    std::vector<QSlider*> sliders;
    QWidget* bar = nullptr;
    AirButton* cancelButton = nullptr;
    AirButton* applyButton = nullptr;
};
