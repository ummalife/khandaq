/*
    KHANDAQ (Figma): fullscreen in-app image viewer, replacing "open in OS" for
    received/sent picture files in the chat. Isolated widget — does not touch the
    file-transfer or send paths.
*/

#pragma once

#include <QDialog>
#include <QElapsedTimer>
#include <QFuture>
#include <QHash>
#include <QPixmap>
#include <QStringList>

class QLabel;
class QPushButton;

class ImageViewerWidget : public QDialog
{
    Q_OBJECT

public:
    explicit ImageViewerWidget(const QString& imagePath, QWidget* parent = nullptr);
    /**
     * KHANDAQ (30.11.2026): the viewer of an album (DESIGN-media-albums.md 1.3): it opens on the
     * item at current of paths, pages through them in their order (the arrow keys, a click on
     * either side), with "2 of 5" over it and the caption under it. A video shows its first
     * picture, and a click on its middle plays it as the system plays it.
     */
    ImageViewerWidget(const QStringList& paths, int current, const QString& caption,
                      QWidget* parent = nullptr);

    static bool isImagePath(const QString& path);

    /** KHANDAQ (task 14, 03.12.2026): the path of the item of an album shown; empty for none. */
    QString shownPath() const;
    /**
     * KHANDAQ (task 14, 03.12.2026, DESIGN-media-albums.md 1.4): Save in the viewer of an album
     * copies the item shown to target, which the person chose (a file of that name is replaced, as
     * the question of the system asked), off the window's thread. Its result: whether it did.
     */
    QFuture<bool> saveShownAs(const QString& target) const;
    /**
     * KHANDAQ (task 14, 03.12.2026): the length said over the video shown, in the words of its
     * cell (AirStrings::durationText); empty over a photo, or a video whose length is not read.
     */
    QString shownVideoLength() const;
    /**
     * KHANDAQ (inbox #137, 04.12.2026): words said under the item at index (0 in the viewer of one
     * picture), after the caption of an album, and to a screen reader while it shows: "Preview
     * only" of a picture a new member got as a preview (docs/DESIGN-history-new-members.md, rule
     * 31). Empty words take them away.
     */
    void setNote(int index, const QString& note);
    /** KHANDAQ (inbox #137): what stands under the item shown, caption and note; empty for none. */
    QString shownWords() const;

protected:
    void wheelEvent(QWheelEvent* event) override;
    void mousePressEvent(QMouseEvent* event) override;
    void keyPressEvent(QKeyEvent* event) override;
    void resizeEvent(QResizeEvent* event) override;
    bool eventFilter(QObject* watched, QEvent* event) override;

private:
    void applyZoom();
    /** Reads the picture of the item at index, or the first one of a video. */
    void showItem(int index);
    /** Pages to the item step away (-1 or +1), as far as the album goes. */
    void page(int step);
    /** KHANDAQ (task 14): asks where the item shown goes, then saves it there (saveShownAs). */
    void saveShown();
    /** KHANDAQ (task 14): Save at the top end corner, as the language reads. */
    void placeSave();
    /**
     * KHANDAQ (task 14): the mark of a video and its length over its picture where the label shows
     * it; hidden over a photo.
     */
    void placeMarks();
    bool isVideo() const;
    /** KHANDAQ (inbox #137): the words under the item shown, and its note to a screen reader. */
    void showWords();

    /**
     * KHANDAQ (01.12.2026, inbox #107): since it opened. A click on a picture of a conversation
     * opens it, and the second click of a double one comes to it, which is nothing to close or to
     * page for.
     */
    QElapsedTimer opened;
    QLabel* imageLabel;
    QPixmap original;
    /** KHANDAQ (task 14): the size the label shows the picture at (applyZoom). */
    QSize shownSize;
    /** KHANDAQ (task 14): what stands over the picture of a video; only in the viewer of an album. */
    QWidget* marks = nullptr;
    /** KHANDAQ (task 14): shownVideoLength. */
    QString videoLength;
    double scale;
    QStringList items;
    int current = 0;
    QLabel* counter = nullptr;
    QLabel* words = nullptr;
    QPushButton* save = nullptr;
    /** KHANDAQ (inbox #137): the caption of an album, and the notes by the index of their item. */
    QString albumCaption;
    QHash<int, QString> notes;
};
