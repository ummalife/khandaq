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

#include "src/model/air/airphotoedit.h"
#include "src/model/air/airphotomarkup.h"

#include <QFont>
#include <QFutureWatcher>
#include <QHash>
#include <QImage>
#include <QObject>
#include <QPointer>
#include <QVector>
#include <QWidget>

#include <functional>

class AirDialog;
class QAbstractButton;
class QLabel;

/**
 * KHANDAQ (parity MED-02, 10.12.2026): Crop and rotate, the editor of a photo before it is sent, as the phones have it
 * on their send screens (Android's uCrop, iOS's TOCropViewController) in our words. It covers the window it opens
 * over, a media screen, dark in both themes as the call screens are: Cancel, the title and Done on top, the photo with
 * its frame, then the proportions (Original, 1:1, 4:3, 3:4, 16:9, 9:16; the one held pressed again lets the frame
 * go free), Rotate (a quarter to the left) and Set back. The frame is dragged by its inside, its edges and its
 * corners; with the keyboard the arrows move it, with Alt they move its right and bottom edges, with Shift ten times
 * as far. Enter is Done, Esc is Cancel, Tab goes round its controls and never behind it.
 */
class AirPhotoEditor : public QWidget
{
    Q_OBJECT
public:
    using Edit = Air::PhotoEdit::Edit;
    using Ratio = Air::PhotoEdit::Ratio;

    /**
     * Opens over the window of anchor on picture (a photo as Air::PhotoEdit::read gives it) at edit. Done runs onDone
     * with the edit made, then closes; Cancel and Esc close with nothing. Null without a window or a picture.
     */
    static AirPhotoEditor* open(QWidget* anchor, const QImage& photo, const Edit& start,
                                std::function<void(const Edit&)> whenDone);

    /** The edit as it stands. */
    Edit edit() const;
    /** The frame on the screen, in the coordinates of the photo's view (photoCanvas). */
    QRect frameOnScreen() const;
    /** The photo's view, which takes the drags and the arrow keys. */
    QWidget* canvas() const;

    /** As the buttons do: a quarter to the left; proportions (pressed again: free); Set back; Done; Cancel. */
    void rotate();
    void choose(Ratio ratio);
    void setBack();
    void done();
    void cancel();

    ~AirPhotoEditor() override;

signals:
    /** It closed: with Done or not. */
    void finished(bool done);

protected:
    void paintEvent(QPaintEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    bool event(QEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;
    bool focusNextPrevChild(bool next) override;

private:
    AirPhotoEditor(QWidget* window, const QImage& photo, const Edit& start);
    void retranslate();
    void restyle();
    /** The view, the pressed proportions and Set back after the edit changed. */
    void showEdit();
    void close(bool withDone);
    QVector<QWidget*> focusOrder() const;

    QImage picture;
    /** The picture at the size of the screen, upright and as turned now: what the view draws. */
    QImage preview;
    QImage previewTurned;
    Edit current;
    std::function<void(const Edit&)> onDone;
    QPointer<QWidget> previousFocus;
    bool closing = false;

    QAbstractButton* cancelButton = nullptr;
    QLabel* title = nullptr;
    QAbstractButton* doneButton = nullptr;
    QWidget* view = nullptr;
    QVector<QPair<Ratio, QAbstractButton*>> ratioButtons;
    QAbstractButton* rotateButton = nullptr;
    QAbstractButton* setBackButton = nullptr;
};

/**
 * KHANDAQ (parity MED-02, 11.12.2026): Draw and write, the second editor of a photo before it is sent, as Android's
 * PhotoMarkupActivity in our words. It is the media screen of Crop and rotate: Cancel, the title and Done on top, the
 * photo, then the six colours (white, black, red, yellow, green, blue), Text and Undo. A drag on the photo draws a
 * line in the colour chosen, a click a dot; a drag on words moves them. Text asks for the words (Add text: Type the
 * words, OK) and puts them in the middle of the photo in the colour chosen. With the keyboard the arrows move the
 * words put or moved last, Shift ten times as far; Ctrl+Z (Command+Z on macOS) is Undo, Enter Done, Esc Cancel, and
 * Tab goes round its controls and never behind it.
 */
class AirPhotoMarkupEditor : public QWidget
{
    Q_OBJECT
public:
    using Mark = Air::PhotoMarkup::Mark;
    using Colour = Air::PhotoMarkup::Colour;

    /**
     * Opens over the window of anchor on picture (a photo as Air::PhotoEdit::read gives it). Done with something drawn
     * or written runs whenDone with a copy of picture with the marks on it (Air::PhotoMarkup::drawn), then closes;
     * Done with nothing, Cancel and Esc close with nothing. Null without a window or a picture.
     */
    static AirPhotoMarkupEditor* open(QWidget* anchor, const QImage& photo,
                                      std::function<void(const QImage& drawn)> whenDone);

    /** What was drawn and written, in the pixels of the picture, in its order. */
    QVector<Mark> marks() const;
    /** The colour of the next line or words. */
    Colour colour() const;
    /** The photo's view, which takes the drags and the arrow keys. */
    QWidget* canvas() const;
    /** Where a point of the picture stands in the view. */
    QPointF onScreen(const QPointF& inPicture) const;
    /** The face the words are drawn in. */
    QFont face() const;

    /** As the controls do: a colour; Add text; the words typed there; Undo; Done; Cancel. */
    void choose(Colour colour);
    void askForText();
    void addWords(const QString& typed);
    void undo();
    void done();
    void cancel();

    ~AirPhotoMarkupEditor() override;

signals:
    /** It closed: with Done or not. */
    void finished(bool done);

protected:
    void paintEvent(QPaintEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    bool event(QEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;
    bool focusNextPrevChild(bool next) override;

private:
    AirPhotoMarkupEditor(QWidget* window, const QImage& photo);
    void retranslate();
    void restyle();
    /** Undo and the swatches after the marks or the colour changed. */
    void showMarks();
    void close(bool withDone);
    QVector<QWidget*> focusOrder() const;

    QImage picture;
    QFont wordsFace;
    std::function<void(const QImage&)> onDone;
    QPointer<QWidget> previousFocus;
    bool closing = false;

    QAbstractButton* cancelButton = nullptr;
    QLabel* title = nullptr;
    QAbstractButton* doneButton = nullptr;
    QWidget* view = nullptr;
    QVector<QPair<Colour, QAbstractButton*>> swatches;
    QAbstractButton* textButton = nullptr;
    QAbstractButton* undoButton = nullptr;
    /** Add text, while it asks. */
    QPointer<AirDialog> textDialog;
    Colour current = Colour::White;
};

/**
 * KHANDAQ (parity MED-02): the photos one dialog before files go edited (GenericChatForm::offerFiles). Edit photo
 * opens a menu, as on the phones: Crop and rotate, or Draw and write. A crop is made on the photo chosen, never on a
 * crop of it: the dialog's line or square holds the file written for the edit, and Crop and rotate opens the photo
 * again at that edit. A drawing is made on the file the line holds, a crop included, as Android's is: it is a photo of
 * its own then, which a later crop starts from and Set back goes back to. The photo chosen is never written. The files
 * written stay once they went (they are read as they are sent, and the conversation opens them); one replaced, or left
 * when the dialog goes without Send, is removed, but a drawing while a crop of it stands for it.
 */
class AirPhotoEdits : public QObject
{
    Q_OBJECT
public:
    /** Edits are written into folders of their own under folder (the pictures of the profile's media). */
    explicit AirPhotoEdits(const QString& folder, QObject* parent = nullptr);
    ~AirPhotoEdits() override;

    /** Whether the file at path can be edited here: a photo the editor takes (Air::PhotoEdit::editable). */
    static bool takes(const QString& path);
    /**
     * Opens the editor over the window of anchor on the photo of path (a photo chosen, or a file written here for
     * it), read off the window's thread. Done runs onEdited with the file that goes now: a new edit written, or the
     * photo chosen again when the edit changes nothing. A photo that cannot be read or written says "Couldn't edit
     * photo" and changes nothing. One at a time: false while another is being read or is open.
     */
    bool edit(QWidget* anchor, const QString& path, std::function<void(const QString& now)> onEdited);
    /**
     * KHANDAQ (11.12.2026): opens Draw and write over the window of anchor on the file at path as it goes now (a photo
     * chosen, or a file written here for it), read off the window's thread at Air::PhotoEdit::longestSide. Done with
     * something drawn runs onEdited with the drawing written, which takes the place of what it was drawn on; nothing
     * drawn, Cancel and Esc change nothing. A photo that cannot be read or written says "Couldn't edit photo". False
     * while another edit is being read or is open.
     */
    bool mark(QWidget* anchor, const QString& path, std::function<void(const QString& now)> onEdited);
    /**
     * KHANDAQ (11.12.2026): Edit photo, as on the phones: a menu under anchor with Crop and rotate (edit) and Draw and
     * write (mark), the first one active, so Enter takes it. False while an edit is being read or is open.
     */
    bool chooseEdit(QWidget* anchor, const QString& path, std::function<void(const QString& now)> onEdited);
    /** Whether an edit is being read or is open. */
    bool busy() const;
    /** The files went: they stay. */
    void keep(const QStringList& paths);
    /**
     * The photo a file of paths stands for, which Crop and rotate opens: the photo chosen of a crop written here, the
     * drawing of a crop of a drawing; the file itself for any other (a drawing is a photo of its own).
     */
    QString originalOf(const QString& path) const;
    /** The editor open now, if one is. */
    AirPhotoEditor* editor() const;
    /** KHANDAQ (11.12.2026): Draw and write open now, if it is. */
    AirPhotoMarkupEditor* markup() const;

signals:
    /** An edit started being read or was closed. */
    void busyChanged();

private:
    struct Written
    {
        QString original;
        Air::PhotoEdit::Edit edit;
    };
    /** A photo as read for the editor, with the colour profile its edit carries (Air::PhotoEdit::read). */
    struct Read
    {
        QImage picture;
        QByteArray icc;
    };
    void opened(QWidget* anchor, const QString& path, const Read& photo,
                std::function<void(const QString& now)> onEdited);
    void failed(QWidget* anchor);
    /** Whether a file written here is what another one written here was made from (a drawing a crop was made of). */
    bool isBase(const QString& path) const;
    /**
     * The line that held path holds now instead: a file written here goes, unless now is that file or another one
     * was made from it; and so does the drawing it was made from, when no line holds it and nothing else stands for it.
     */
    void let(const QString& path, const QString& now);

    QString folder;
    /** The files written here and not kept, by their path. */
    QHash<QString, Written> written;
    QPointer<QFutureWatcher<Read>> reading;
    QPointer<AirPhotoEditor> openEditor;
    QPointer<AirPhotoMarkupEditor> openMarkup;
};
