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
#include "src/model/air/airexchange.h"
#include "src/model/air/airwallpaper.h"

#include <QImage>
#include <QPointer>
#include <QVector>
#include <QWidget>

#include <functional>

class AirButton;
class AirColourWarnings;
class AirQrButton;
class AirSwitch;
class AirTextField;
class QLabel;
class QScrollArea;
class QVariantAnimation;
class QVBoxLayout;
class Settings;

namespace Air {
struct QrOutcome;
}

/**
 * KHANDAQ (task 16, stage 5): an imported appearance drawn before it is applied (design/DESIGN.md, "Export and
 * import, in detail"): a conversation of theirs and ours in its palette on its own side, over its wallpaper, in its
 * message size, Heavier and line spacing, then two rows of the chat list at its density. It draws, and keeps
 * nothing of the person.
 */
class AirAppearancePreview : public QWidget
{
    Q_OBJECT
public:
    explicit AirAppearancePreview(QWidget* parent = nullptr);

    /**
     * What is drawn: palette on the side dark says, wallpaper with its picture (a photo that travelled, or the
     * device's own one the look keeps), the text settings and the density of look; compact for a look without one.
     */
    void setLook(const Air::Exchange::Look& look, const Air::Derive::Palette& palette, bool dark,
                 const Air::Wallpaper::Entry& wallpaper, const QImage& picture, bool compact);
    const Air::Derive::Palette& palette() const;
    bool drawsDark() const;
    bool drawsCompact() const;
    /** The message font drawn: the look's size, Heavier and faces. */
    QFont messageFont() const;
    /** The line of a message drawn: grown with its size and with the look's spacing. */
    qreal messageLine() const;
    const Air::Wallpaper::Entry& wallpaper() const;

    QSize sizeHint() const override;
    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    /** The height of the conversation at width. */
    int conversationHeight(int width) const;
    int listHeight() const;

    Air::Exchange::Look shown;
    Air::Derive::Palette colours = Air::Derive::Palette();
    bool dark = false;
    bool compact = true;
    Air::Wallpaper::Entry entry;
    QImage picture;
};

/** A ring whose quarter turns while it shows: a file or a picture being read. */
class AirBusyRing : public QWidget
{
    Q_OBJECT
public:
    explicit AirBusyRing(QWidget* parent = nullptr);
    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void showEvent(QShowEvent* event) override;
    void hideEvent(QHideEvent* event) override;

private:
    QVariantAnimation* turning = nullptr;
};

/**
 * KHANDAQ (task 16, stage 5): Export appearance, a page of Settings in place of Appearance: Back, Include my photo
 * (N KB), off each time the page opens and shown only while the wallpaper of every chat is a photo whose file is here,
 * Save as a file, Show code (or the line of a look too large for a code), Copy link. The file holds the look (and the
 * photo when it is included); the link and its code never hold a photo.
 */
class AirExportPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirExportPage(Settings& settings, QWidget* parent = nullptr);

    /** Opens on the appearance in force, the photo not included. */
    void open();
    /** The look the page exports now: the document as it is saved, read as Air::Exchange::lookOf reads it. */
    Air::Exchange::Look look() const;
    /** The link of the look, which Show code and Copy link give. */
    QString link() const;
    /** Whether Include my photo is offered: the wallpaper of every chat is a photo whose file is here. */
    bool offersPhoto() const;
    bool includesPhoto() const;
    void setIncludePhoto(bool include);
    /** Whether Show code is offered: the link fits in a code. */
    bool offersCode() const;
    /**
     * Save as a file: the system's save dialog (askPath) on appearance-YYYY-MM-DD.khandaq-appearance in the home
     * folder, the file written whole (QSaveFile), then a toast; a notice if it could not be written.
     */
    void saveFile();
    /** Show code: the QR code of the link over the window, at error correction M, Copy link its verb. */
    void showCode();
    /** Copy link: the link on the clipboard (copyText), and a toast that says so. */
    void copyLink();

    void retranslate();
    void setMargins(const QMargins& margins);

    /** Where the file goes: the system's save dialog (QFileDialog); the tests stand in. An empty path is no choice. */
    std::function<QString(QWidget* parent, const QString& title, const QString& path, const QString& filter)> askPath;
    /** The clipboard of the system; the tests stand in. */
    std::function<void(const QString& text)> copyText;

signals:
    void backRequested();

protected:
    void changeEvent(QEvent* event) override;

private:
    void build();
    void restyle();
    void showState();
    /** The stored picture of the wallpaper of every chat, read whole when the photo is included. */
    QByteArray photoBytes() const;

    Settings& settings;
    bool includePhoto = false;
    QVBoxLayout* column = nullptr;
    AirButton* back = nullptr;
    QLabel* title = nullptr;
    QWidget* photoRow = nullptr;
    QLabel* photoLabel = nullptr;
    AirSwitch* photoSwitch = nullptr;
    AirButton* saveButton = nullptr;
    AirButton* codeButton = nullptr;
    QLabel* tooLarge = nullptr;
    AirButton* copyButton = nullptr;
};

/**
 * KHANDAQ (task 16, stage 5): Import appearance, a page of Settings in place of Appearance: Back, Choose a file, and
 * Paste a link with its field, Import and Scan QR (APP-07: the menu of New contact's, the camera first; the link a code
 * holds is read as one pasted). A file is read off the main thread with a
 * ring meanwhile; a refused one says its words under the ways. What comes in is shown in the preview, with the
 * warnings of its colours and their Fix and Keep, what Apply replaces and, when its photo did not travel, that the
 * wallpaper stays; Apply waits for an unreadable colour. Nothing is written until Apply; Cancel, Back and leaving put
 * nothing in place.
 */
class AirImportPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirImportPage(Settings& settings, QWidget* parent = nullptr);

    /** The ways, with nothing read. */
    void open();
    /** Cancel, Back or leaving: back to the ways, whatever was read or is being read dropped; nothing written. */
    void cancel();
    /** Choose a file: the system's open dialog (pickFile), any name; then readFile. Cancelling it changes nothing. */
    void chooseFile();
    /** The file at path read off the main thread, its picture decoded there too: the preview, or the line of why not. */
    void readFile(const QString& path);
    /**
     * Import of the field: the first link in its text (docs/LINKS.md §6). An appearance's is read here; a person's,
     * a group's or one of ours refused goes to the router (linkOpened); text with no link of ours says so here.
     */
    void importPasted();
    /**
     * What Scan QR read (AirQrButton::done): a link of ours goes into the field and is imported as one pasted; an ID,
     * a key or a code not ours is no link of ours, and what read nothing says so in the words of Scan QR.
     */
    void takeCode(const Air::QrOutcome& outcome);
    /** A look read from a link: its preview; the device's own wallpaper is drawn where its photo is kept. */
    void previewLook(const Air::Exchange::Look& look);
    /**
     * Apply: the look written as a whole through the document (Settings::applyAppearanceLook); a photo that
     * travelled encoded again off the main thread first, under a new id. Nothing while Apply waits.
     */
    void apply();

    bool isPreviewing() const;
    /** A file is being read, or a photo encoded for Apply. */
    bool isBusy() const;
    bool applyWaits() const;
    /** The look of the preview, with what Fix changed. */
    Air::Exchange::Look look() const;
    /** The words under the ways: a file's refusal, or that pasted text holds no link of ours. */
    QString refusalText() const;
    QStringList warningLines() const;
    /** The lines under the preview, in their order. */
    QStringList noticeLines() const;
    AirAppearancePreview* preview() const;
    AirTextField* linkField() const;

    void retranslate();
    void setMargins(const QMargins& margins);

    /** The system's open dialog (QFileDialog), any file; the tests stand in. An empty path is no choice. */
    std::function<QString(QWidget* parent, const QString& title)> pickFile;
    /** Whether the system is dark, for a look that follows it. */
    std::function<bool()> systemDark;

signals:
    void backRequested();
    /** Apply wrote the look: the page goes back to Appearance. */
    void applied();
    /** A link that is not an appearance's, or one refused by its envelope: for the router (docs/LINKS.md §7). */
    void linkOpened(const QString& text);
    /** A pasted link of an appearance whose look is refused: "damaged" or "update", said by the link's error screen. */
    void linkRefused(const QString& message);
    /** A file was read, or Apply's work ended (written or not). */
    void settled();

protected:
    void changeEvent(QEvent* event) override;
    void hideEvent(QHideEvent* event) override;

private:
    void build();
    void restyle();
    void showState();
    /** The palettes of both sides of the look, its warnings, and the preview drawn again. */
    void derive();
    void refuse(const QString& code);
    /** The device's own wallpaper under a look whose photo is kept, its picture read off the main thread. */
    void readKeptPicture();
    void choose(bool dark, Air::Derive::Seed seed, QRgb colour);
    int screenLongest() const;

    Settings& settings;
    Air::Exchange::Look current;
    bool previewing = false;
    bool reading = false;
    bool writing = false;
    /** Each read, decode or write: one that ends after a newer one began, or after Cancel, is dropped. */
    quint64 round = 0;
    QString refusal;
    /** The picture of a photo that travelled, decoded at this screen's size, and its samples. */
    QImage travelled;
    QVector<QRgb> travelledSamples;
    /** The device's own wallpaper and its picture, drawn where the look's photo is kept. */
    Air::Wallpaper::Entry kept;
    QImage keptPicture;
    Air::Derive::Colours lightColours = Air::Derive::Colours();
    Air::Derive::Colours darkColours = Air::Derive::Colours();
    Air::Derive::Custom light;
    Air::Derive::Custom night;
    bool custom = false;
    AirTokens::Theme base = AirTokens::Theme::Air;

    QScrollArea* scroller = nullptr;
    QVBoxLayout* column = nullptr;
    AirButton* back = nullptr;
    QLabel* title = nullptr;
    QWidget* ways = nullptr;
    AirButton* fileButton = nullptr;
    QLabel* pasteLabel = nullptr;
    AirTextField* field = nullptr;
    AirButton* importButton = nullptr;
    AirQrButton* qrButton = nullptr;
    AirBusyRing* ring = nullptr;
    QLabel* refusalLabel = nullptr;
    QWidget* shownPart = nullptr;
    AirAppearancePreview* previewView = nullptr;
    AirColourWarnings* warnings = nullptr;
    QLabel* replaces = nullptr;
    QLabel* photoLine = nullptr;
    QWidget* bar = nullptr;
    AirButton* cancelButton = nullptr;
    AirButton* applyButton = nullptr;
    QLabel* waits = nullptr;
};
