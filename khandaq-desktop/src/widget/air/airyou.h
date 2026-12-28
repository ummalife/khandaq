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

#include "src/model/air/airmodel.h"
#include "src/model/air/airyou.h"
#include "src/widget/air/airtokens.h"

#include <QAbstractButton>
#include <QPixmap>
#include <QWidget>

#include <functional>

class AirButton;
class AirIconButton;
class AirNameCheck;
class AirTextField;
class ContentLayout;
class IProfileInfo;
class QBoxLayout;
class QGridLayout;
class QLabel;
class QScrollArea;
class QVBoxLayout;

/**
 * The QR code of your link: dark modules on a white card in both themes, what cameras read best.
 * KHANDAQ (My profile, task 20, DESIGN-my-profile.md 4.2): qr-compact a side unless said, each
 * module a whole number of device pixels and never under qr-module-min; the rest goes to the
 * white margin round the quiet zone.
 */
class AirQrCard : public QWidget
{
    Q_OBJECT
public:
    explicit AirQrCard(QWidget* parent = nullptr);

    void setCode(const Air::QrModules& modules);
    const Air::QrModules& code() const;
    /** The side the card wants, quiet zone and margin included; it grows for a code that needs it. */
    void setSide(int side);
    /** The card as it draws itself at its size, at devicePixelRatio. */
    QImage picture(qreal devicePixelRatio) const;
    /**
     * The side of one module in device pixels, in a square of sidePixels for a code of modules a
     * side and its quiet zone: a whole number, at least one.
     */
    static int modulePixels(int modules, int sidePixels);

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;

private:
    void paintCard(QPainter& painter, qreal devicePixelRatio) const;

    Air::QrModules modules;
    int side;
};

/** Your photo, or your initials on the ink tile of the "you" block; a click offers to change it. */
class AirYouPhoto : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirYouPhoto(QWidget* parent = nullptr);

    /** A null photo shows the initials of name. */
    void setPerson(const QString& name, const QPixmap& photo);
    bool hasPhoto() const;
    /**
     * KHANDAQ (beta ideas 2026-11-20): with no photo the tile offers one, a plus on the sunken
     * ground in place of the initials: at first launch, where the photo can be skipped.
     */
    void setOffersPhoto(bool offers);
    /** KHANDAQ (My profile, task 20): the side of the tile and its corners; 64 and card unless said. */
    void setSide(int side, int radius);
    /**
     * KHANDAQ (task 20): the state of your node as a dot at the bottom end corner, in a ring of the
     * ground of the page, as on the phones.
     */
    void setStateDot(AirTokens::Color color);

    QSize sizeHint() const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    QString name;
    QPixmap photo;
    bool hovered = false;
    bool offersPhoto = false;
    int side;
    int radius;
    /** The colour of the state dot; -1 while there is none. */
    int dotColor = -1;
};

/**
 * KHANDAQ (My profile, task 20): one of the four actions of the page: a round glyph over its words,
 * centred, or the glyph at the start and the words beside it when the tiles stand one a row.
 */
class AirYouTile : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirYouTile(const QString& iconName, QWidget* parent = nullptr);

    /** The glyph in the danger colours: an action that cannot be taken back. */
    void setDanger(bool danger);
    /** One tile a row: the glyph at the start, the words beside it. */
    void setWide(bool wide);
    bool isWide() const;
    /** Whether the words stand under the glyph in a tile width wide: two lines at most, no word cut. */
    bool fitsUpright(int width) const;

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
    bool hasHeightForWidth() const override;
    int heightForWidth(int width) const override;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    /** Where the words stand in a tile of width. */
    QRect wordsRect(int width) const;

    QString iconName;
    bool danger = false;
    bool wide = false;
    bool hovered = false;
};

/**
 * KHANDAQ (My profile, task 20): the state of your node under your name, in the words of the
 * Network screen (NET-01) beside the dot of the "you" block. A press opens the Network screen.
 */
class AirPresencePill : public QAbstractButton
{
    Q_OBJECT
public:
    explicit AirPresencePill(QWidget* parent = nullptr);

    void setState(Air::NetworkState state);
    Air::NetworkState state() const;
    /** The dot of a state, as the "you" block draws it. */
    static AirTokens::Color dotColor(Air::NetworkState state);

    QSize sizeHint() const override;
    QSize minimumSizeHint() const override;
    /** The words as the pill draws them: cut with "..." only when it has less room than it asks. */
    QString shownText() const;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;
    void changeEvent(QEvent* event) override;

private:
    Air::NetworkState network = Air::NetworkState::Connecting;
    bool hovered = false;
};

/**
 * KHANDAQ (My profile, task 20): the card of your QR code: its title and what it is for beside the
 * code, or under it where the card stands beside who you are, or over it when the words do not fit
 * beside it. A press opens the code full screen.
 */
class AirYouQrButton : public QAbstractButton
{
    Q_OBJECT
public:
    enum class Shape
    {
        /** The words at the start, the code at the end. */
        Beside,
        /** The code over the words, the card standing upright. */
        Upright,
        /** The words over the code, which stands in the middle. */
        Stacked,
    };

    explicit AirYouQrButton(QWidget* parent = nullptr);

    AirQrCard* code() const;
    QLabel* titleLabel() const;
    QLabel* hintLabel() const;
    void setShape(Shape shape);
    Shape shape() const;
    /** Whether the words fit beside the code in a card width wide, no word cut. */
    bool wordsFitBeside(int width) const;
    /** The width the card takes when it stands upright. */
    int uprightWidth() const;

protected:
    void paintEvent(QPaintEvent* event) override;
    void enterEvent(QEvent* event) override;
    void leaveEvent(QEvent* event) override;

private:
    QBoxLayout* box = nullptr;
    QLabel* title = nullptr;
    QLabel* hint = nullptr;
    AirQrCard* card = nullptr;
    Shape current = Shape::Beside;
    bool hovered = false;
};

/**
 * My profile (E17; KHANDAQ, task 20, docs/DESIGN-my-profile.md), in the content column: who you are
 * first (your photo with the state of your node, your name, the state in words, your status), the
 * four actions (Share profile, Copy link, Copy ID, Reset link), then the compact card of your QR
 * code, which opens it full screen. Beside who you are where there is room. Then Details with the
 * three parts of your ID, the password, the profile file, Log out with what it means and, apart at
 * the very bottom, deleting the profile. More (three dots) gathers what the page does to you. Every
 * question is asked over the window, every outcome is said in a toast and every failure in a
 * dialog that names the operation.
 */
class AirYouPage : public QWidget
{
    Q_OBJECT
public:
    explicit AirYouPage(IProfileInfo& profileInfo, QWidget* parent = nullptr);
    ~AirYouPage() override;

    /** Puts the page into the content column of contentLayout and shows it. */
    void showIn(ContentLayout* contentLayout);
    /** Whether the page is on screen; its window is brought to attention when it is. */
    bool isShown() const;
    /** Reads your ID, name, status, password and profile file again. */
    void refresh();
    /** Your photo as the "you" block has it: null while you have none. */
    void setPhoto(const QPixmap& photo);
    /** KHANDAQ (task 20): the state of your node, as the line under your name in the band has it. */
    void setNetwork(Air::NetworkState state);
    /** The question Log out asks; the tray and the menu bar ask it here too. */
    void askLogout();
    /**
     * KHANDAQ (names, 30.11.2026, NAMES.md §3.5): Fix of the name band for a name kept from before
     * the name rules: the field takes it as the rules clean it, with the error of the name under
     * it (of the empty field when nothing is left). Nothing is saved until Enter.
     */
    void offerNameFix();
    /** KHANDAQ (task 20): your QR code full screen, with Copy QR code and Save QR code. */
    void showQrFullScreen();
    /**
     * Export, wherever it is offered (You, Settings > Profile transfer): KHANDAQ (PRF-02) the
     * encrypted backup first and the .tox file under it (AirBackup::askExport), over the window of
     * anchor.
     */
    static void askExport(QWidget* anchor, IProfileInfo& info);
    /** KHANDAQ (PRF-02): the .tox file alone, under the encrypted backup of Export profile. */
    static void askExportTox(QWidget* anchor, IProfileInfo& info);
    static void finishExport(QWidget* anchor, IProfileInfo& info, const QString& path);
    /**
     * KHANDAQ (task 20): the room from which the card of the code stands beside who you are: the
     * list column, the gap and the card (DESIGN-my-profile.md 2.2).
     */
    static constexpr int besideRoom = AirTokens::Size::listColumn + AirTokens::Space::s32
                                      + AirTokens::Size::qrCompact + 2 * AirTokens::Space::s16;

    /**
     * Where Save QR code puts the picture: the system's save dialog (QFileDialog), which gives a
     * name typed without .png the suffix; the tests stand in. An empty path is no choice.
     */
    std::function<QString(QWidget* parent, const QString& title, const QString& path,
                          const QString& filter)>
        askPath;

    // What the file and password dialogs give back.
    void applyPhoto(const QString& path);
    void applySaveQr(const QString& path);
    void applyExport(const QString& path);
    void applyRename(const QString& name);
    void applyNewPassword(const QString& password);

signals:
    /** KHANDAQ (task 20): the state under your name was pressed: it opens the Network screen. */
    void networkRequested();

protected:
    void paintEvent(QPaintEvent* event) override;
    void changeEvent(QEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    enum class Field
    {
        Name,
        Status,
    };

    QVBoxLayout* section(QVBoxLayout* column, QLabel** title);
    void arrange(int width);
    /** The four tiles in one row, two rows of two or one a row: what their words fit. */
    void arrangeTiles(int room);
    /** Puts the words of every label at the start edge of the interface, whatever their script. */
    void alignLabels();
    void retranslate();
    void restyle();
    void refreshId();
    void refreshFields();
    void refreshProfile();
    /** Keeps an edit of the field within the bytes Tox carries. */
    void keepWithin(Field which);
    /**
     * Saves the field when editing ends; an emptied name takes the name back. KHANDAQ (names,
     * 30.11.2026, NAMES.md §3.3): a name the name rules refuse is not saved: the field keeps it,
     * with the error under it.
     */
    void commit(Field which);
    /** Puts the saved value back into the field. */
    void revert(Field which);
    /** KHANDAQ (task 20): the caret into the field, all of its text chosen, the field in view. */
    void edit(Field which);
    AirTextField* fieldOf(Field which) const;
    QString savedValue(Field which) const;
    QImage qrPicture() const;
    /** A toast over the window, while the page is on screen. */
    void say(const QString& text);
    void showPhotoMenu();
    void choosePhoto();
    void saveQr();
    void exportProfile();
    void rename();
    void askPassword();
    void askRemovePassword();
    /** KHANDAQ (links, task 11): your link (docs/LINKS.md §4.1); a tox: link if it cannot be built. */
    QString ownLink() const;
    void showShareMenu();
    void showMoreMenu();
    /**
     * Changes the antispam, so old links, QR codes and the old ID stop taking new requests (§10);
     * KHANDAQ (task 20, F2): the one way to change it, asked first in the danger colours.
     */
    void askResetLink();
    void toggleDetails();
    void askDelete();
    QString logoutMessage() const;

    IProfileInfo& profileInfo;
    QScrollArea* scroller = nullptr;
    QWidget* content = nullptr;
    QVBoxLayout* page = nullptr;
    QLabel* heading = nullptr;
    AirIconButton* moreButton = nullptr;
    /** Who you are and your status, the four actions and the card of the code. */
    QGridLayout* top = nullptr;
    QWidget* identity = nullptr;
    AirYouPhoto* photoButton = nullptr;
    AirTextField* nameField = nullptr;
    AirIconButton* nameEdit = nullptr;
    AirPresencePill* presence = nullptr;
    QWidget* statusCard = nullptr;
    QLabel* statusQuote = nullptr;
    AirTextField* statusField = nullptr;
    AirIconButton* statusEdit = nullptr;
    QWidget* tiles = nullptr;
    QGridLayout* tileGrid = nullptr;
    /** KHANDAQ (links, task 11): Share profile, whose menu has the code's own, and Copy link. */
    AirYouTile* shareButton = nullptr;
    AirYouTile* copyLinkButton = nullptr;
    AirYouTile* copyIdButton = nullptr;
    AirYouTile* resetLinkButton = nullptr;
    AirYouQrButton* qrButton = nullptr;
    /** Whether the card of the code stands beside who you are; -1 before the first layout. */
    int besideNow = -1;
    /** How many tiles stand in a row; 0 before the first layout. */
    int tileColumns = 0;
    QAbstractButton* detailsButton = nullptr;
    QWidget* idPlate = nullptr;
    QLabel* connectionTitle = nullptr;
    QLabel* connectionValue = nullptr;
    QLabel* partTitles[3] = {nullptr, nullptr, nullptr};
    QLabel* partValues[3] = {nullptr, nullptr, nullptr};
    QLabel* passwordTitle = nullptr;
    QLabel* passwordText = nullptr;
    QBoxLayout* passwordActions = nullptr;
    AirButton* passwordButton = nullptr;
    AirButton* passwordRemoveButton = nullptr;
    QLabel* fileTitle = nullptr;
    QLabel* fileName = nullptr;
    QLabel* fileNote = nullptr;
    QBoxLayout* fileActions = nullptr;
    AirButton* renameButton = nullptr;
    AirButton* exportButton = nullptr;
    AirButton* folderButton = nullptr;
    AirButton* logoutButton = nullptr;
    QLabel* logoutNote = nullptr;
    AirButton* deleteButton = nullptr;
    QPixmap photoPixmap;
    Air::NetworkState network = Air::NetworkState::Connecting;
    /** What each field held after the last edit, within its bytes. */
    QString typedName;
    QString typedStatus;
    /** KHANDAQ (names, 30.11.2026): the error of the name under its field. */
    QLabel* nameError = nullptr;
    AirNameCheck* nameCheck = nullptr;
    /** offerNameFix put a name nobody typed yet in the field: leaving it saves nothing. */
    bool nameFixOffered = false;
};
