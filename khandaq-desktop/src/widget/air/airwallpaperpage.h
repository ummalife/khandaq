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
class QVariantAnimation;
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
    /**
     * KHANDAQ (task 16, stage 3, part 3): Your photo's tile shows a progress ring while the picture is decoded,
     * blurred or written.
     */
    void setBusy(bool busy);
    bool isBusy() const;

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;

    /**
     * KHANDAQ (follow-ups 09.12; design/DESIGN.md "Chat backgrounds"): a name takes a second line under its tile where
     * one is not enough, as on the phones, broken between words; only a longer one is cut at its end.
     */
    static constexpr int maxNameLines = 2;
    /** A name as drawn under a tile `width` wide: its lines, and whether a line had to be cut at its end. */
    struct NameLines
    {
        QStringList lines;
        bool whole = true;
    };
    static NameLines nameLines(const QString& name, const QFont& font, int width);
    /** The lines its own name takes in the weight of a tile chosen, so that choosing it moves nothing. */
    int nameLineCount() const;

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    void nextCheckState() override;
    void hideEvent(QHideEvent* event) override;

private:
    /** Your photo before a photo is chosen, or without its file: sunken, with the plus glyph in ink-3. */
    void paintEmpty(QPainter& painter, const QRect& box) const;
    void paintRing(QPainter& painter, const QRect& box) const;

    QString tileId;
    AirWallpaper::Look shown;
    bool busy = false;
    /** The ring's turn, while it shows; nothing turns at rest. */
    QVariantAnimation* turning = nullptr;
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
 *
 * KHANDAQ (task 16, stage 3, part 3): Your photo, the last tile ("Your photo", in detail): empty, it opens the
 * system's dialog; with a photo it shows it as the side in force draws it, and Choose another photo comes under its
 * Dim (of the side in force) and, before Apply, its Blur. The picture is decoded at the size it is kept at, blurred
 * and encoded off the main thread; the page holds the scaled picture and one blurred preview, no more, and drops
 * them when it goes. Apply writes the file, then the document, then the sweep.
 */
class AirWallpaperPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirWallpaperPage(Settings& settings, QWidget* parent = nullptr);
    ~AirWallpaperPage() override;

    /**
     * The name of a wallpaper, the value of the row Chat wallpaper: None, Gradient, Radial, a pattern's name, Solid
     * colour (an entry a newer version wrote), Your photo. Given what is drawn (Settings::getDrawnChatWallpaper), a
     * photo without its file is None.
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
    /** The tile of an id (none, gradient, radial, a pattern's, solid, photo), for a choice and the tests. */
    AirWallpaperTile* tile(const QString& id) const;
    /**
     * KHANDAQ (task 16, stage 3, part 3): Choose another photo, and Your photo's tile before a photo: the system's
     * dialog (pickPhoto), then the picture decoded off the main thread at the size it is kept at; a picture that does
     * not open says so in the page's line, and the page stays as it was. Cancelling the dialog changes nothing.
     */
    void choosePhoto();
    /** Whether a photo's work runs: its decoding, its blur, its samples or its writing (the tile shows its ring). */
    bool photoBusy() const;
    /** The pictures the page holds: the scaled one of a photo chosen here and its blurred preview, at most two. */
    int heldPictures() const;
    /** The longer side in pixels of the screen the window is on: a photo is kept at most at it. */
    int screenLongest() const;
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
    /**
     * Your photo asks for a picture here: the system's open dialog with the formats QImageReader reads
     * (QFileDialog); the tests stand in. An empty path is no choice.
     */
    std::function<QString(QWidget* parent)> pickPhoto;

signals:
    /** Back: the page goes back to Appearance, or a chat's to where it was opened from. */
    void backRequested();
    /** A photo's work ended: decoded, blurred, its stored picture read, or written (or failed). */
    void photoSettled();

protected:
    /** A chat's page stands on the ground of Settings over the conversation. */
    void paintEvent(QPaintEvent* event) override;
    void showEvent(QShowEvent* event) override;
    /**
     * A chat's page hidden (another chat, the window hidden) puts back what it opened with. Either page hidden
     * drops the pictures of a photo and its work: nothing is written.
     */
    void hideEvent(QHideEvent* event) override;
    /** Esc on a chat's page is Back. */
    void keyPressEvent(QKeyEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    enum class Slider
    {
        Intensity,
        Scale,
        Brightness,
        /** A photo's, of the side in force. */
        Dim,
        /** A photo chosen on this page and not applied yet. */
        Blur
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
    /** KHANDAQ (task 16, stage 3, part 3): the samples a photo's fit and warnings take: its own, else none. */
    QVector<QRgb> samplesFor(const Air::Wallpaper::Entry& entry) const;
    /** look with the picture of its photo, when the page holds it. */
    AirWallpaper::Look withPicture(AirWallpaper::Look look) const;
    /** The photo chosen here and not applied yet is what entry shows. */
    bool pendingIn(const Air::Wallpaper::Entry& entry) const;
    /** Every work on a photo is dropped and its pictures go: nothing of it is written. */
    void dropPhoto();
    /** The picture of the stored photo opened with, read off the main thread for the preview and the tile. */
    void readStoredPhoto();
    /** The blur of the photo chosen here, off the main thread: its preview and samples again, then the fit. */
    void blurPhoto(int blur);
    /** Apply of a photo chosen here: encoded off the main thread, then its file, the document and the sweep. */
    void writePhoto();
    void showPhotoBusy();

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

    /**
     * KHANDAQ (task 16, stage 3, part 3): the photo Your photo's tile stands for (the stored one opened with, or one
     * chosen here), none for an empty tile; the samples its fit takes.
     */
    Air::Wallpaper::Entry photoChoice;
    QVector<QRgb> photoSamples;
    /** A photo chosen here, upright at its kept size, until it is written; none otherwise. */
    QImage scaledPicture;
    /** What the preview and the tile draw of the photo: the scaled picture blurred, or the stored file read. */
    QImage previewPicture;
    /** The id of the photo previewPicture is of. */
    QString previewOf;
    /** The photo of previewOf is chosen here and its file is not written yet. */
    bool photoPending = false;
    /** "This picture could not be opened" stands in the page's line. */
    bool photoUnreadable = false;
    bool photoDecoding = false;
    bool photoBlurring = false;
    bool photoReading = false;
    bool photoWriting = false;
    /** Apply was pressed while the photo's work ran: the file, the document and the sweep follow it. */
    bool applyWaiting = false;
    /** A new round drops every work of a photo begun before it. */
    quint64 photoRound = 0;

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
    /** KHANDAQ (task 16, stage 3, part 3): in Blur's place once the photo is written, and Choose another photo. */
    QLabel* blurAgain = nullptr;
    AirButton* chooseAnother = nullptr;
    AirButton* resetButton = nullptr;
    QWidget* bar = nullptr;
    AirButton* cancelButton = nullptr;
    AirButton* applyButton = nullptr;
};
