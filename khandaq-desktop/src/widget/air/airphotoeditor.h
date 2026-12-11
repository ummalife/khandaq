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

#include <QFutureWatcher>
#include <QHash>
#include <QImage>
#include <QObject>
#include <QPointer>
#include <QVector>
#include <QWidget>

#include <functional>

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
 * KHANDAQ (parity MED-02): the photos one dialog before files go edited (GenericChatForm::offerFiles). Each edit is
 * made on the photo chosen, never on an edit of it: the dialog's line or square holds the file written for the edit,
 * and Edit photo opens the photo again at that edit. The photo chosen is never written. The files written stay once
 * they went (they are read as they are sent, and the conversation opens them); one replaced, or left when the dialog
 * goes without Send, is removed.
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
    /** Whether an edit is being read or is open. */
    bool busy() const;
    /** The files went: they stay. */
    void keep(const QStringList& paths);
    /** The photo chosen a file of paths stands for (the file itself when it is not an edit written here). */
    QString originalOf(const QString& path) const;
    /** The editor open now, if one is. */
    AirPhotoEditor* editor() const;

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

    QString folder;
    /** The files written here and not kept, by their path. */
    QHash<QString, Written> written;
    QPointer<QFutureWatcher<Read>> reading;
    QPointer<AirPhotoEditor> openEditor;
};
