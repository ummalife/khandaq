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
#include "src/widget/air/airtokens.h"

#include <QAbstractButton>
#include <QColor>
#include <QVector>
#include <QWidget>

#include <functional>
#include <vector>

class AirButton;
class AirSegment;
class AirTextPreview;
class QLabel;
class QScrollArea;
class QVBoxLayout;
class Settings;

/**
 * KHANDAQ (task 16, stage 2b, part 3): a choice of Your colours: "Theme's" or "Other colour" as a pill with a dot
 * of its colour (a plus while Other colour holds none), or a swatch as a circle (design/DESIGN.md, "The swatches,
 * drawn"). The chosen one has the ring of the theme cards and is checked for a screen reader.
 */
class AirColourChip : public QAbstractButton
{
    Q_OBJECT
public:
    enum class Kind
    {
        Swatch,
        Pill
    };

    explicit AirColourChip(Kind kind, QWidget* parent = nullptr);

    /** The colour shown; 0 for none (a plus). */
    void setColour(QRgb colour);
    QRgb colour() const;
    void setMarked(bool marked);
    bool isMarked() const;

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void nextCheckState() override;

private:
    Kind kind;
    QRgb shown = 0;
};

/**
 * A group of Your colours: "Theme's", the swatches of its seed and "Other colour", wrapped to the
 * width given, 8 apart both ways. KHANDAQ (task 16, stage 3, part 2): the Solid colour of a chat's
 * wallpaper offers the swatches of the ground and Other colour without "Theme's" (offersThemes false).
 */
class AirColourGroup : public QWidget
{
    Q_OBJECT
public:
    AirColourGroup(Air::Derive::Seed seed, QWidget* parent = nullptr, bool offersThemes = true);

    Air::Derive::Seed seed() const;
    /**
     * What the group shows on a side: themesColour is the base theme's colour, chosen the person's colour
     * of the seed on that side (0 for none); the ring is on Theme's while there is none, on the
     * swatch of that colour, else on Other colour.
     */
    void showSide(bool dark, QRgb themesColour, QRgb chosen);
    /**
     * What the group shows for a colour of both sides (a chat's Solid colour, design/DESIGN.md "A
     * wallpaper for one chat, in detail"): the swatches as on the side shown (dark true: the dark
     * one); the ring on the swatch whose light and dark colours both are these, else on Other
     * colour, which shows the colour of the side shown.
     */
    void showBothSides(bool dark, QRgb light, QRgb darkColour);
    AirColourChip* themesChip() const;
    AirColourChip* swatchChip(int index) const;
    AirColourChip* otherChip() const;
    int swatchCount() const;
    void retranslate();

    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;
    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

signals:
    void themesPicked();
    void swatchPicked(int index);
    void otherPicked();

protected:
    void resizeEvent(QResizeEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    /** Lays the chips out at width; the height they take. */
    int place(int width, bool lay) const;

    Air::Derive::Seed groupSeed;
    QVector<AirTokens::Derive::Swatch> swatches;
    /** Theme's, the swatches and Other colour, in their order. */
    QVector<AirColourChip*> chips;
    AirColourChip* themes = nullptr;
    std::vector<AirColourChip*> swatchChips;
    AirColourChip* other = nullptr;
};

/**
 * The warnings of a person's colours on both sides (design/DESIGN.md, "Your colours"), a line each with Fix where
 * there is one and Keep but for an unreadable one: the same code and seed on both sides is one line, the others name
 * their side. A warning kept goes until its colour changes. KHANDAQ (task 16, stage 5): Your colours and the preview
 * of an imported appearance show them alike.
 */
class AirColourWarnings : public QWidget
{
    Q_OBJECT
public:
    explicit AirColourWarnings(QWidget* parent = nullptr);

    /**
     * The warnings of the colours now on the light side and on the night side (dark, or black), derived as light
     * and night; a warning kept whose colour changed shows again.
     */
    void setState(const Air::Derive::Custom& light, const Air::Derive::Custom& night,
                  const Air::Derive::Colours& nowLight, const Air::Derive::Colours& nowDark);
    /** No warning kept: every one shows. */
    void clearKept();
    /** The words of the warnings shown, in their order. */
    QStringList lines() const;

    /** Fix of a line: the seed of a side (dark: the night side) is to be colour; called for each side it fixes. */
    std::function<void(bool dark, Air::Derive::Seed seed, QRgb colour)> choose;
    /** After Fix chose, or Keep: the colours are to be derived again, or the lines shown again. */
    std::function<void()> changed;

private:
    struct Shown
    {
        /** A line of both sides when both is true; otherwise of the dark side when dark is true. */
        bool both = false;
        bool dark = false;
        Air::Derive::Warning warning;
        /** The fix of the dark side for a line of both. */
        Air::Derive::Warning darkWarning;
    };
    struct Kept
    {
        bool dark;
        Air::Derive::Seed seed;
        Air::Derive::Code code;
        QRgb colour;
    };

    void fix(const Shown& line);
    void keep(const Shown& line);
    QVector<Shown> visibleWarnings() const;
    QString lineText(const Shown& line) const;
    void showLines();

    QVector<Air::Derive::Warning> lightWarnings;
    QVector<Air::Derive::Warning> nightWarnings;
    Air::Derive::Colours nowLight = Air::Derive::Colours();
    Air::Derive::Colours nowDark = Air::Derive::Colours();
    QVector<Kept> kept;
    QVBoxLayout* rows = nullptr;
};

/**
 * Your colours (design/DESIGN.md, "Your colours"), a page of Settings in place of Appearance: Back,
 * the preview of the text settings in the colours chosen on the side edited and the warnings of
 * both sides under it, the segment of the side, the four groups, Reset colours, and the bar of
 * Apply and Cancel from the first change on. The base is the theme in force when the page opens;
 * nothing is written until Apply, which makes the theme "custom" with the colours of both sides.
 */
class AirColoursPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirColoursPage(Settings& settings, QWidget* parent = nullptr);
    ~AirColoursPage() override;

    /** Starts from the theme in force: its base, and the colours stored when their base is that theme. */
    void open();
    /** Cancel: the colours the page opened with, the bar gone; nothing is written. */
    void cancel();
    /** Apply: the theme becomes "custom" with the colours chosen. Nothing happens while Apply waits. */
    void apply();
    bool hasChanges() const;
    /** Whether Apply waits: a colour of either side leaves text unreadable. */
    bool applyWaits() const;
    AirTokens::Theme base() const;
    /** The colours chosen now, of the light and of the dark side. */
    Air::Derive::Colours chosen(bool dark) const;
    /** The side edited: false light, true dark (black edits the dark seeds). */
    bool editsDark() const;
    void editDark(bool dark);
    /** The palette the preview draws: the colours chosen on the side edited. */
    const Air::Derive::Palette& previewPalette() const;
    /** The words of the warnings shown, in their order. */
    QStringList warningLines() const;

    void retranslate();
    void setMargins(const QMargins& margins);

    /**
     * Other colour asks for a colour here: the system's picker without alpha (QColorDialog); the
     * tests stand in. An invalid colour is no choice.
     */
    std::function<QColor(const QColor& initial, QWidget* parent)> pickColour;

signals:
    /** Back: the page goes back to Appearance. */
    void backRequested();

private:
    void build();
    void restyle();
    /** Derives both sides again, after a change of the colours. */
    void derive();
    /** The page as the colours, the side and the warnings say. */
    void showState();
    void choose(Air::Derive::Seed seed, bool dark, QRgb colour);
    void pickThemes(Air::Derive::Seed seed);
    void pickSwatch(Air::Derive::Seed seed, int index);
    void pickOther(Air::Derive::Seed seed);
    void reset();
    Air::Derive::Side darkSide() const;

    Settings& settings;
    AirTokens::Theme baseTheme = AirTokens::Theme::Air;
    Air::Derive::Colours startLight = Air::Derive::Colours();
    Air::Derive::Colours startDark = Air::Derive::Colours();
    Air::Derive::Colours nowLight = Air::Derive::Colours();
    Air::Derive::Colours nowDark = Air::Derive::Colours();
    bool dark = false;
    Air::Derive::Custom light;
    Air::Derive::Custom night;
    /** The side the dark colours were derived on, dark or black; light before the first derivation. */
    Air::Derive::Side nightSide = Air::Derive::Side::Light;

    QScrollArea* scroller = nullptr;
    QVBoxLayout* column = nullptr;
    AirButton* back = nullptr;
    QLabel* title = nullptr;
    AirTextPreview* preview = nullptr;
    AirColourWarnings* warnings = nullptr;
    AirSegment* sides = nullptr;
    QVector<QLabel*> groupTitles;
    QVector<AirColourGroup*> groups;
    AirButton* resetButton = nullptr;
    QWidget* bar = nullptr;
    AirButton* cancelButton = nullptr;
    AirButton* applyButton = nullptr;
    QLabel* waits = nullptr;
};
